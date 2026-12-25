# 安全部署清单

> 本文档列出的项，**本地开发可放宽，生产部署必须逐条落实**。
> 每项均标注依据（来源于 2026-10-31 三轮攻击测试的实测结论）。

## 一、必须配置的环境变量

| 变量 | 说明 | 不配置的后果 |
|---|---|---|
| `KB_JWT_SECRET` | JWT 签名密钥，**32 字节以上随机串** | 启动失败（已强制） |
| `KB_MASTER_KEY` | 模型 API Key 的 AES/GCM 加密主密钥，32 位以上 | 启动失败（已强制） |

生成方式：
```bash
openssl rand -base64 48
```

## 二、数据库与中间件口令（当前为弱默认值，生产必须修改）

| 组件 | 当前状态 | 生产要求 |
|---|---|---|
| MySQL root | `root` | 改为强口令，并**改用非 root 业务账号** |
| MinIO | `minioadmin / minioadmin` | 改强口令 |
| **Redis** | ✅ **已加固**（见下） | 保持 |

### Redis 加固现状（2026-10-31 已完成）

`D:\redis\Redis-x64-5.0.14.1\redis.windows.conf` 已追加：

```conf
requirepass <32 字节随机口令>
rename-command FLUSHALL ""
rename-command FLUSHDB ""
rename-command CONFIG ""
rename-command KEYS ""
bind 127.0.0.1
protected-mode yes
dir D:\redis\Redis-x64-5.0.14.1   # 绝对路径，避免启动目录不同导致 RDB 找不到
```

**实测验证**：

| 检查 | 结果 |
|---|---|
| 无密码连接 | `NOAUTH Authentication required` ✅ |
| 带密码连接 | `PONG` ✅ |
| `KEYS *` | `ERR unknown command` ✅ 已禁用 |
| `FLUSHALL` / `FLUSHDB` | `ERR unknown command` ✅ 已禁用 |
| `CONFIG GET` | `ERR unknown command` ✅ 已禁用 |
| `DBSIZE` / `SCAN` | 正常 ✅ |

**应用侧配套**：
- `application.yml`：`password: ${REDIS_PASSWORD}`（**已去掉默认空值**，缺失即启动失败，避免静默连不上）
- `scripts/run-backend.bat`：已注入 `set REDIS_PASSWORD=...`

**⚠️ 部署时必须同步**：设置 `REDIS_PASSWORD` 环境变量，值与 Redis `requirepass` 一致。

### 历史危害记录（加固前，实测证据）

加固前 Redis 监听 `127.0.0.1:6379` 且无密码，攻击者拿到本机权限后可直接：

| 命令 | 危害 |
|---|---|
| `KEYS kb:cache:v2:*` | 读取全部问答缓存（含完整答案与引用） |
| `SET <任意key>` | **缓存投毒**——伪造答案返回给用户 |
| `DEL kb:cache:*` | 清空缓存，触发全量 LLM 调用（成本攻击） |
| `CONFIG GET/SET` | 读取/修改运行参数 |
| `FLUSHALL` | 清空整个 Redis |

以上均已通过 `requirepass` + `rename-command` 封堵。

## 三、接口暴露面

| 项 | 当前状态 | 生产要求 |
|---|---|---|
| Swagger / Knife4j | **默认关闭**（`KB_API_DOC_ENABLED` 未设时为 false），且已从鉴权白名单移除 | 保持关闭；如需开启，设 `KB_API_DOC_ENABLED=true` 并确保仅内网可访问 |
| `/actuator/health`、`/actuator/info` | 匿名可访问（仅返回状态，无敏感信息） | 可接受；如需收紧，从 `JwtAuthFilter` 白名单移除 |
| `/actuator/env`、`/beans`、`/heapdump` | 需认证 | 保持 |

## 四、端口暴露

Docker 部署（`compose.yaml`）只暴露前端 8081，**配置正确**。

**本机开发环境**注意：MySQL(3306) / 后端(8080) / MinIO(9000,9001) 当前监听所有网卡（`::`）。生产环境应：

- MySQL：`bind-address = 127.0.0.1`
- Spring Boot：`server.address: 127.0.0.1`
- MinIO：`--address :9000` 限定内网

## 五、初始化管理员

`V1__init.sql` 内置 `admin / admin123`。**生产环境首次登录后立即修改密码**，或直接删除该初始账号改用自建管理员。

## 六、已具备的防护（无需额外配置）

以下经三轮攻击测试（68 项）实测有效：

| 类别 | 防护效果 |
|---|---|
| JWT | 算法固定 HS384；`alg=none`、签名篡改、100 次随机伪造、`kid`/`jku` 注入全部 401 |
| SQL 注入 | 全参数化；9 种 payload + 时间盲注全部无效 |
| 文件上传 | 扩展名白名单 + 魔数校验 + 20MB 限制 + UUID 重命名；PHP/JSP/双扩展名/路径穿越/EXE 全部拦截 |
| 越权 | 跨库文档、会话、审批全部 403/404；管理端点逐项 `requireAdmin` |
| XSS | AI 回答 `markdown-it html:false`；引用与分块手写转义（含 `"`/`'`） |
| 提示注入 | 文档内注入指令被 `PromptBuilder` 过滤；模型未泄露 system prompt |
| 限流 | 50 并发登录触发 23 次 429；失败 5 次锁定账号 |
| 依赖 | Spring Boot 3.2.5 / Lucene 9.11.1 / PDFBox 3.0.3 / POI 5.3.0 均不在已知高危 CVE 影响范围 |

## 七、部署前自检命令

```bash
# 1. Redis 是否有密码（应返回错误或无输出）
redis-cli CONFIG GET requirepass

# 2. Swagger 是否关闭（应返回 401/404）
curl -s -o /dev/null -w "%{http_code}" http://<host>:8080/v3/api-docs

# 3. 未授权访问业务接口（应返回 401）
curl -s -o /dev/null -w "%{http_code}" http://<host>:8080/api/kb

# 4. 健康检查（应返回 200，且不含依赖详情）
curl -s http://<host>:8080/actuator/health
```