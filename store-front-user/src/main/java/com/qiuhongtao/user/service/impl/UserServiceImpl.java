package com.qiuhongtao.user.service.impl;

import com.alibaba.druid.util.StringUtils;
import com.qiuhongtao.param.PageParam;
import com.qiuhongtao.pojo.User;
import com.qiuhongtao.user.mapper.UserMapper;
import com.qiuhongtao.user.service.UserService;
import com.qiuhongtao.utils.R;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.store.security.PasswordService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
public class UserServiceImpl implements UserService {

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordService passwordService;

    @Override
    public List<User> list() {
        List<User> users = userMapper.selectList(null);
        for (User user : users) {
            user.setPassword(null);
        }
        return users;
    }

    /**
     * 检查账号是否可用
     */
    @Override
    public R check(String userName) {
        if (StringUtils.isEmpty(userName)) {
            return R.fail("账号为null,不可用!");
        }
        QueryWrapper<User> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("user_name", userName);
        Long count = userMapper.selectCount(queryWrapper);
        if (count > 0) {
            return R.fail("账号已经存在,不可用!");
        }
        return R.ok("账号不存在,可以使用!");
    }

    /**
     * 账号注册：密码使用 BCrypt 哈希存储
     */
    @Override
    public R register(User user) {
        if (user == null || StringUtils.isEmpty(user.getUserName()) || StringUtils.isEmpty(user.getPassword())) {
            return R.fail("账号或者密码为null,注册失败!");
        }
        QueryWrapper<User> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("user_name", user.getUserName());
        Long count = userMapper.selectCount(queryWrapper);
        if (count > 0) {
            return R.fail("账号已经存在,不可用!");
        }
        user.setPassword(passwordService.encode(user.getPassword()));
        int rows = userMapper.insert(user);
        user.setPassword(null);
        if (rows > 0) {
            log.info("UserServiceImpl.register 注册成功, userId={}", user.getUserId());
            return R.ok("注册成功!");
        }
        return R.fail("注册失败,请稍后重试!");
    }

    /**
     * 登录：BCrypt 校验；历史 MD5 数据在校验通过后自动升级为 BCrypt
     */
    @Override
    public R login(User user) {
        if (user == null || StringUtils.isEmpty(user.getUserName()) || StringUtils.isEmpty(user.getPassword())) {
            return R.fail("账号或者密码为null,登录失败!");
        }
        QueryWrapper<User> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("user_name", user.getUserName());
        User loginUser = userMapper.selectOne(queryWrapper);
        if (loginUser == null || !passwordService.matches(user.getPassword(), loginUser.getPassword())) {
            return R.fail("账号或者密码错误,登录失败!");
        }
        if (passwordService.isLegacyHash(loginUser.getPassword())) {
            try {
                loginUser.setPassword(passwordService.encode(user.getPassword()));
                userMapper.updateById(loginUser);
                log.info("用户 userId={} 的历史密码哈希已升级为 BCrypt", loginUser.getUserId());
            } catch (Exception e) {
                log.warn("升级历史密码哈希失败, userId={}, reason={}", loginUser.getUserId(), e.getMessage());
            }
        }
        // 不向调用方返回密码哈希
        loginUser.setPassword(null);
        return R.ok("登录成功!", loginUser);
    }

    /**
     * 分页查询（后台管理使用），隐藏密码字段
     */
    @Override
    public R listPage(PageParam pageParam) {
        IPage<User> page = new Page<>(pageParam.getCurrentPage(), pageParam.getPageSize());
        page = userMapper.selectPage(page, null);
        List<User> records = page.getRecords();
        for (User user : records) {
            user.setPassword(null);
        }
        return R.ok("查询成功!", records, page.getTotal());
    }

    @Override
    public Object remove(Integer userId) {
        if (userId == null) {
            return R.fail("删除用户数据失败!");
        }
        int rows = userMapper.deleteById(userId);
        if (rows > 0) {
            return R.ok("删除用户数据成功!");
        }
        return R.fail("删除用户数据失败!");
    }

    /**
     * 修改用户信息（后台管理使用）
     * - 未传密码或密码等于原哈希：保持原密码不变
     * - 传入新密码：用 BCrypt 重新编码
     */
    @Override
    public Object update(User user) {
        if (user == null || user.getUserId() == null) {
            return R.fail("用户修改失败：缺少用户ID");
        }
        User existing = userMapper.selectById(user.getUserId());
        if (existing == null) {
            return R.fail("用户不存在");
        }
        String submittedPassword = user.getPassword();
        if (submittedPassword == null || submittedPassword.trim().isEmpty()
                || submittedPassword.equals(existing.getPassword())) {
            user.setPassword(null);
        } else {
            user.setPassword(passwordService.encode(submittedPassword));
        }
        int rows = userMapper.updateById(user);
        if (rows == 0) {
            return R.fail("用户修改失败!");
        }
        return R.ok("用户修改成功");
    }
}
