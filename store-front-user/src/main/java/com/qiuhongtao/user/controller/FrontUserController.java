package com.qiuhongtao.user.controller;

import com.qiuhongtao.param.PageParam;
import com.qiuhongtao.pojo.User;
import com.qiuhongtao.user.service.EmailService;
import com.qiuhongtao.user.service.UserService;
import com.qiuhongtao.utils.R;
import com.store.security.JwtUtil;
import com.store.security.Roles;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpSession;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

@RestController
@RequestMapping("user")
public class FrontUserController {

    private static final long CODE_TTL_MS = 5 * 60 * 1000L;
    private static final long CODE_RESEND_MS = 60 * 1000L;
    private static final int CODE_MAX_ATTEMPTS = 5;

    @Autowired
    private UserService userService;

    @Autowired
    private EmailService emailService;

    @Autowired
    private JwtUtil jwtUtil;

    /**
     * 后台管理调用（由鉴权拦截器限制为 ADMIN）
     */
    @GetMapping("list")
    public List<User> list() {
        return userService.list();
    }

    @PostMapping("listpage")
    public R listPage(@RequestBody PageParam pageParam) {
        return userService.listPage(pageParam);
    }

    @PostMapping("remove")
    public Object remove(@RequestBody Integer userId) {
        return userService.remove(userId);
    }

    @PostMapping("update")
    public Object update(@RequestBody User user) {
        return userService.update(user);
    }

    @PostMapping("check")
    public R check(@RequestBody User user) {
        return userService.check(user.getUserName());
    }

    @PostMapping("register")
    public R register(@RequestBody User user) {
        return userService.register(user);
    }

    /**
     * 登录成功返回 {token, user}，后续请求需携带 Authorization: Bearer <token>
     */
    @PostMapping("login")
    public R login(@RequestBody User user) {
        R result = userService.login(user);
        Object data = result.getData();
        if (!R.SUCCESS_CODE.equals(result.getCode()) || !(data instanceof User)) {
            return result;
        }
        User loginUser = (User) data;
        String token = jwtUtil.createToken(loginUser.getUserId(), loginUser.getUserName(), Roles.USER);
        Map<String, Object> response = new HashMap<>();
        response.put("token", token);
        response.put("user", loginUser);
        return R.ok("登录成功!", response);
    }

    /**
     * 发送注册邮箱验证码：同一 session 60 秒内只能发送一次，验证码 5 分钟有效
     */
    @PostMapping("getcode")
    public R email(@RequestBody Map<String, String> body, HttpSession httpSession) {
        String email = body.get("email");
        if (email == null || !email.matches("^[\\w.+-]+@[\\w.-]+\\.[A-Za-z]{2,}$")) {
            return R.fail("邮箱格式不正确");
        }
        Object lastSentAt = httpSession.getAttribute("codeSentAt");
        long now = System.currentTimeMillis();
        if (lastSentAt instanceof Long && now - (Long) lastSentAt < CODE_RESEND_MS) {
            return R.fail("验证码发送过于频繁,请稍后再试");
        }
        int code = 1000 + new Random().nextInt(8999);
        httpSession.setAttribute("code", String.valueOf(code));
        httpSession.setAttribute("codeTime", now);
        httpSession.setAttribute("codeAttempts", 0);
        httpSession.setAttribute("codeEmail", email);
        httpSession.setAttribute("codeSentAt", now);
        boolean sent = emailService.sendEmail(email, "用户注册验证码", "欢迎注册,您的验证码为:" + code + ",5分钟内有效。");
        if (sent) {
            return R.ok("获取成功");
        }
        httpSession.removeAttribute("code");
        httpSession.removeAttribute("codeTime");
        httpSession.removeAttribute("codeAttempts");
        return R.fail("获取失败");
    }

    /**
     * 校验邮箱验证码：限制尝试次数与有效期，修复原实现空指针问题
     */
    @PostMapping("checkcode")
    public R code(@RequestBody Map<String, String> body, HttpSession httpSession) {
        Object code = httpSession.getAttribute("code");
        Object codeTime = httpSession.getAttribute("codeTime");
        if (!(code instanceof String) || !(codeTime instanceof Long)) {
            return R.fail("验证码不存在或已失效,请重新获取");
        }
        if (System.currentTimeMillis() - (Long) codeTime > CODE_TTL_MS) {
            clearCode(httpSession);
            return R.fail("验证码已过期,请重新获取");
        }
        int attempts = 0;
        Object attemptsObj = httpSession.getAttribute("codeAttempts");
        if (attemptsObj instanceof Integer) {
            attempts = (Integer) attemptsObj;
        }
        if (attempts >= CODE_MAX_ATTEMPTS) {
            clearCode(httpSession);
            return R.fail("验证码错误次数过多,请重新获取");
        }
        httpSession.setAttribute("codeAttempts", attempts + 1);
        String submitted = body == null ? null : body.get("code");
        if (submitted != null && code.equals(submitted)) {
            clearCode(httpSession);
            return R.ok("校验成功");
        }
        return R.fail("校验失败");
    }

    private void clearCode(HttpSession httpSession) {
        httpSession.removeAttribute("code");
        httpSession.removeAttribute("codeTime");
        httpSession.removeAttribute("codeAttempts");
        httpSession.removeAttribute("codeEmail");
    }
}
