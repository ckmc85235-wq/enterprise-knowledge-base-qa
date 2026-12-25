package com.kb.module.auth.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.kb.common.api.PageQuery;
import com.kb.common.api.PageResult;
import com.kb.module.auth.dto.AuthDTO;
import com.kb.module.auth.entity.User;

public interface UserService extends IService<User> {

    AuthDTO.LoginResponse login(String username, String password);

    AuthDTO.LoginResponse register(AuthDTO.RegisterRequest req);

    AuthDTO.UserVO me();

    void logout();

    PageResult<AuthDTO.UserVO> page(PageQuery query);

    AuthDTO.UserVO createUser(AuthDTO.UserCreateRequest req);

    AuthDTO.UserVO updateUser(Long id, AuthDTO.UserUpdateRequest req);

    void resetPassword(Long id, String password);

    void remove(Long id);
}
