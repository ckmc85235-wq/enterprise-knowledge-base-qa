package com.kb.module.auth.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.kb.common.api.ErrorCode;
import com.kb.common.api.PageQuery;
import com.kb.common.api.PageResult;
import com.kb.common.constant.CommonConstants;
import com.kb.common.exception.BusinessException;
import com.kb.module.admin.service.AuditService;
import com.kb.module.auth.dto.AuthDTO;
import com.kb.module.auth.entity.User;
import com.kb.module.auth.mapper.UserMapper;
import com.kb.module.auth.service.TokenService;
import com.kb.module.auth.service.UserService;
import com.kb.security.JwtUtil;
import com.kb.security.SecurityContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {

    private static final String FAIL_KEY_PREFIX = "kb:auth:fail:";
    private static final String REVOKED_KEY_PREFIX = "kb:user:revoked:";
    private static final int MAX_FAILS = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    private static final Set<String> ALLOWED_ROLES = Set.of("USER", "KB_ADMIN", "ADMIN");
    /** 用户名不存在时用于消耗等量 BCrypt 时间的假哈希（防时序枚举，值本身无意义） */
    private static final String DUMMY_HASH = "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private final JwtUtil jwtUtil;
    private final StringRedisTemplate redisTemplate;
    private final AuditService auditService;
    private final TokenService tokenService;
    private final com.kb.common.util.RateLimiter rateLimiter;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Value("${kb.allow-user-create:true}")
    private boolean kbCreateAllowed;

    @Override
    public AuthDTO.LoginResponse login(String username, String password) {
        // fail-closed 一致性：Redis 不可用时不允许登录（否则发的 token 无法被吊销检查覆盖）
        try {
            redisTemplate.getConnectionFactory().getConnection().ping();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "认证服务暂时不可用，请稍后再试");
        }
        String ip = clientIp();
        rateLimiter.check("login", ip, 20, "登录过于频繁，请稍后再试");
        String failKey = FAIL_KEY_PREFIX + ip + ":" + username;
        String failKeyUnknown = FAIL_KEY_PREFIX + ip + ":__nx__";
        try {
            String fails = redisTemplate.opsForValue().get(failKey);
            if (fails != null && Long.parseLong(fails) >= MAX_FAILS) {
                throw locked(failKey);
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("login lock check skipped: {}", e.getMessage());
        }
        User user = getOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username)
                .last("LIMIT 1"));
        // 统一模糊文案，防用户名枚举（不区分"不存在"与"密码错"）
        // __nx__ 锁只在"用户不存在"分支检查：反枚举仍然生效，但不会连带锁掉同 IP 的正常登录（防 DoS）
        if (user == null) {
            String failsUnknown = redisTemplate.opsForValue().get(failKeyUnknown);
            if (failsUnknown != null && Long.parseLong(failsUnknown) >= MAX_FAILS) {
                throw locked(failKeyUnknown);
            }
            // 时序防护：对固定的假哈希也执行一次 BCrypt 比对，消除"用户不存在(5ms) vs 存在(60ms)"的时间差，
            // 否则可通过响应时间批量枚举有效用户名
            passwordEncoder.matches(password, DUMMY_HASH);
            recordFail(failKeyUnknown);
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }
        if (!passwordEncoder.matches(password, user.getPassword())) {
            recordFail(failKey);
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }
        try {
            redisTemplate.delete(failKey);
        } catch (Exception ignored) {
        }
        return buildLoginResponse(user);
    }

    private BusinessException locked(String failKey) {
        long minutes = 1;
        try {
            Long expire = redisTemplate.getExpire(failKey, TimeUnit.MINUTES);
            if (expire != null && expire > 0) {
                minutes = expire;
            }
        } catch (Exception ignored) {
        }
        return new BusinessException(ErrorCode.LOGIN_LOCKED,
                "失败次数过多，账号已锁定，请 " + minutes + " 分钟后重试");
    }

    private void recordFail(String failKey) {
        rateLimiter.incr(failKey, LOCK_DURATION);
    }

    private String clientIp() {
        try {
            jakarta.servlet.http.HttpServletRequest request =
                    ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes()).getRequest();
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                String first = forwarded.split(",")[0].trim();
                if (!first.isEmpty()) {
                    return first;
                }
            }
            return request.getRemoteAddr();
        } catch (Exception e) {
            return "unknown";
        }
    }

    @Override
    public AuthDTO.LoginResponse register(AuthDTO.RegisterRequest req) {
        // 注册防刷：单 IP 10 次/小时（复用 Redis）
        String ip = clientIp();
        String regKey = "kb:auth:reg:" + ip;
        Long regCount = rateLimiter.incr(regKey, Duration.ofHours(1));
        if (regCount != null && regCount > 10) {
            throw new BusinessException(ErrorCode.RATE_LIMITED, "注册过于频繁，请 1 小时后再试");
        }
        long count = count(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, req.getUsername()));
        if (count > 0) {
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }
        User user = new User();
        user.setUsername(req.getUsername());
        user.setPassword(passwordEncoder.encode(req.getPassword()));
        user.setRealName(req.getRealName());
        user.setEmail(req.getEmail());
        user.setRole(CommonConstants.ROLE_USER);
        user.setDeleted(0);
        try {
            save(user);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 预检查看不见 @TableLogic 软删行，唯一索引兜底：软删用户名永久占用，并发注册竞态也在此收口
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }
        auditService.log("USER_REGISTER", user.getUsername(), "ip=" + ip);
        // 自动登录：注册成功直接签发 token
        return buildLoginResponse(user);
    }

    /** 统一签发双令牌并组装登录响应（登录与注册共用） */
    private AuthDTO.LoginResponse buildLoginResponse(User user) {
        AuthDTO.LoginResponse resp = new AuthDTO.LoginResponse();
        try {
            tokenService.cleanExpired(user.getId());
            Map<String, Object> issued = tokenService.issueTokens(user);
            resp.setToken((String) issued.get("token"));
            resp.setRefreshToken((String) issued.get("refreshToken"));
            resp.setExpiresIn((Long) issued.get("expiresIn"));
        } catch (Exception e) {
            log.warn("issue token failed, fallback to access-only: {}", e.getMessage());
            resp.setToken(jwtUtil.createToken(user.getId(), user.getUsername(), user.getRole()));
        }
        resp.setUserId(user.getId());
        resp.setUsername(user.getUsername());
        resp.setRole(user.getRole());
        resp.setRealName(user.getRealName());
        return resp;
    }

    @Override
    public void logout() {
        Long uid = SecurityContext.getUserId();
        if (uid == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未登录");
        }
        revoke(uid);
        // 同时吊销该用户全部刷新令牌，防止登出后仍能换新访问令牌
        try {
            tokenService.revokeAll(uid);
        } catch (Exception e) {
            log.warn("revoke refresh tokens failed: {}", e.getMessage());
        }
        auditService.log("LOGOUT", String.valueOf(uid), null);
    }

    @Override
    public AuthDTO.UserVO me() {
        Long userId = SecurityContext.getUserId();
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        User user = getById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        AuthDTO.UserVO vo = toVO(user);
        vo.setCanCreateKb("ADMIN".equals(user.getRole()) || kbCreateAllowed);
        return vo;
    }

    @Override
    public PageResult<AuthDTO.UserVO> page(PageQuery query) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<User>().orderByDesc(User::getId);
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            wrapper.like(User::getUsername, query.getKeyword().trim());
        }
        Page<User> page = page(new Page<>(query.getPageNum(), query.getPageSize()), wrapper);
        List<AuthDTO.UserVO> list = page.getRecords().stream().map(this::toVO).toList();
        return PageResult.of(page.getTotal(), list);
    }

    @Override
    public AuthDTO.UserVO createUser(AuthDTO.UserCreateRequest req) {
        if (req.getRole() != null && !ALLOWED_ROLES.contains(req.getRole())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "非法角色");
        }
        long count = count(new LambdaQueryWrapper<User>().eq(User::getUsername, req.getUsername()));
        if (count > 0) {
            throw new BusinessException(ErrorCode.USERNAME_EXISTS);
        }
        User user = new User();
        user.setUsername(req.getUsername());
        user.setPassword(passwordEncoder.encode(req.getPassword()));
        user.setRealName(req.getRealName());
        user.setEmail(req.getEmail());
        user.setRole(req.getRole() == null ? CommonConstants.ROLE_USER : req.getRole());
        user.setDeleted(0);
        save(user);
        auditService.log("USER_CREATE", String.valueOf(user.getId()), user.getUsername() + ":" + user.getRole());
        return toVO(user);
    }

    @Override
    public AuthDTO.UserVO updateUser(Long id, AuthDTO.UserUpdateRequest req) {
        User user = getById(id);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        if (req.getRole() != null) {
            if (!ALLOWED_ROLES.contains(req.getRole())) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "非法角色");
            }
            if ("ADMIN".equals(user.getRole()) && !"ADMIN".equals(req.getRole()) && adminCount() <= 1) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "最后一个管理员不可降级");
            }
        }
        if (req.getRealName() != null) {
            user.setRealName(req.getRealName());
        }
        if (req.getEmail() != null) {
            user.setEmail(req.getEmail());
        }
        if (req.getPhone() != null) {
            user.setPhone(req.getPhone());
        }
        if (req.getRole() != null && !req.getRole().equals(user.getRole())) {
            user.setRole(req.getRole());
            revoke(id);
        }
        updateById(user);
        auditService.log("USER_UPDATE", String.valueOf(id), "role=" + user.getRole());
        return toVO(user);
    }

    @Override
    public void resetPassword(Long id, String password) {
        User user = getById(id);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        user.setPassword(passwordEncoder.encode(password));
        updateById(user);
        // 改密必须同时吊销刷新令牌：只吊销访问令牌时，旧 refreshToken 仍能换出 iat 晚于吊销时间的新令牌
        tokenService.revokeAll(id);
        revoke(id);
        auditService.log("USER_PASSWORD", String.valueOf(id), user.getUsername());
    }

    @Override
    public void remove(Long id) {
        Long current = SecurityContext.getUserId();
        if (id.equals(current)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不能删除自己");
        }
        User user = getById(id);
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        if ("ADMIN".equals(user.getRole()) && adminCount() <= 1) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "最后一个管理员不可删除");
        }
        removeById(id);
        revoke(id);
        auditService.log("USER_DELETE", String.valueOf(id), user.getUsername());
    }

    private long adminCount() {
        return count(new LambdaQueryWrapper<User>().eq(User::getRole, "ADMIN"));
    }

    private void revoke(Long id) {
        // fail-closed：吊销失败必须让调用方感知（登出/改密/改角色后旧 token 仍可用是安全问题）
        redisTemplate.opsForValue().set(REVOKED_KEY_PREFIX + id,
                String.valueOf(System.currentTimeMillis() / 1000), Duration.ofDays(7));
    }

    private AuthDTO.UserVO toVO(User u) {
        AuthDTO.UserVO vo = new AuthDTO.UserVO();
        vo.setId(u.getId());
        vo.setUsername(u.getUsername());
        vo.setRealName(u.getRealName());
        vo.setEmail(u.getEmail());
        vo.setPhone(u.getPhone());
        vo.setAvatar(u.getAvatar());
        vo.setRole(u.getRole());
        vo.setCreateTime(u.getCreateTime());
        return vo;
    }
}
