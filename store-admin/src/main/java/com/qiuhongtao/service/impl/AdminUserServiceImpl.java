package com.qiuhongtao.service.impl;

import com.qiuhongtao.mapper.AdminUserMapper;
import com.qiuhongtao.param.AdminUserParam;
import com.qiuhongtao.pojo.AdminUser;
import com.qiuhongtao.service.AdminUserService;
import com.qiuhongtao.utils.R;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.store.security.PasswordService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class AdminUserServiceImpl extends ServiceImpl<AdminUserMapper, AdminUser> implements AdminUserService {

    @Autowired
    private PasswordService passwordService;

    /**
     * 后台管理登录：BCrypt 校验，兼容历史 MD5 哈希并在登录成功后升级
     */
    @Override
    public R login(AdminUserParam adminUserParam) {
        if (adminUserParam == null || adminUserParam.getUserAccount() == null
                || adminUserParam.getUserPassword() == null) {
            return R.fail("账号或者密码错误!");
        }
        QueryWrapper<AdminUser> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("user_account", adminUserParam.getUserAccount());
        AdminUser adminUser = this.getOne(queryWrapper);
        if (adminUser == null || !passwordService.matches(adminUserParam.getUserPassword(), adminUser.getUserPassword())) {
            return R.fail("账号或者密码错误!");
        }
        if (passwordService.isLegacyHash(adminUser.getUserPassword())) {
            try {
                adminUser.setUserPassword(passwordService.encode(adminUserParam.getUserPassword()));
                this.updateById(adminUser);
                log.info("管理员 userId={} 的历史密码哈希已升级为 BCrypt", adminUser.getUserId());
            } catch (Exception e) {
                log.warn("管理员历史密码哈希升级失败, userId={}, reason={}", adminUser.getUserId(), e.getMessage());
            }
        }
        // 不向调用方或 session 返回密码哈希
        adminUser.setUserPassword(null);
        return R.ok("用户登录成功!", adminUser);
    }
}
