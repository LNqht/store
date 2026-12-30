package com.qiuhongtao.controller;

import com.qiuhongtao.param.AdminUserParam;
import com.qiuhongtao.pojo.AdminUser;
import com.qiuhongtao.service.AdminUserService;
import com.qiuhongtao.utils.R;
import com.store.security.JwtUtil;
import com.store.security.Roles;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpSession;

@Slf4j
@Controller
@RequestMapping("/user")
public class AdminUserController {

    @Autowired
    private AdminUserService adminUserService;

    @Autowired
    private JwtUtil jwtUtil;

    @GetMapping("logout")
    @ResponseBody
    public Object logout(HttpSession session) {
        session.invalidate();
        return R.ok("退出登录成功!");
    }

    /**
     * 后台登录：图形验证码 + 账号密码校验。
     * 成功后把管理员 JWT 放入 session，供 Feign 调用下游服务时透传，下游据此做 ADMIN 角色校验。
     */
    @PostMapping("login")
    @ResponseBody
    public Object login(@Validated AdminUserParam adminUserParam, BindingResult bindingResult, HttpSession session) {
        if (bindingResult.hasErrors()) {
            log.info("AdminUserController.login 参数异常");
            return R.fail("登录失败,核心参数为null");
        }
        String varCode = adminUserParam.getVerCode();
        Object captchaObj = session.getAttribute("captcha");
        // 验证码一次性使用，校验后立即失效
        session.removeAttribute("captcha");
        if (varCode == null || captchaObj == null || !varCode.equalsIgnoreCase(captchaObj.toString())) {
            return R.fail("登录失败,验证码错误!");
        }
        R r = adminUserService.login(adminUserParam);
        Object data = r.getData();
        if (!R.SUCCESS_CODE.equals(r.getCode()) || !(data instanceof AdminUser)) {
            return r;
        }
        AdminUser adminUser = (AdminUser) data;
        session.setAttribute("userInfo", adminUser);
        String adminToken = jwtUtil.createToken(adminUser.getUserId(), adminUser.getUserAccount(), Roles.ADMIN);
        session.setAttribute("adminToken", adminToken);
        return r;
    }
}
