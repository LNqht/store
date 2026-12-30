package com.store.smoke;

import com.store.security.JwtUtil;
import com.store.security.Roles;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.LocalServerPort;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 冒烟验证：Spring Boot 能发现 spring.factories 中的 SecurityAutoConfiguration，
 * 拦截器被正确注册，并按公开/用户/管理员规则返回 200/401/403。
 */
@SpringBootTest(
        classes = SecurityAutoConfigTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "JWT_SECRET=01234567890123456789012345678901",
                "JWT_EXPIRE_HOURS=24",
                "INTERNAL_API_TOKEN=0123456789abcdef0123456789abcdef",
                "spring.autoconfigure.exclude=" +
                        "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration," +
                        "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration," +
                        "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration," +
                        "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration," +
                        "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration," +
                        "org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration," +
                        "org.springframework.boot.autoconfigure.cache.CacheAutoConfiguration"
        })
class SecurityAutoConfigTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(ProbeController.class)
    static class TestApplication {
    }

    @RestController
    static class ProbeController {
        @PostMapping("/product/detail")
        public String publicEndpoint() {
            return "public";
        }

        @PostMapping("/cart/list")
        public String userEndpoint() {
            return "user";
        }

        @PostMapping("/user/list")
        public String adminEndpoint() {
            return "admin";
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JwtUtil jwtUtil;

    private ResponseEntity<String> post(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set("Authorization", "Bearer " + token);
        }
        return restTemplate.exchange("http://localhost:" + port + path, HttpMethod.POST,
                new HttpEntity<>("{}", headers), String.class);
    }

    @Test
    void autoConfigurationAndRoleRulesWork() {
        String userToken = jwtUtil.createToken(1, "alice", Roles.USER);
        String adminToken = jwtUtil.createToken(99, "admin", Roles.ADMIN);

        assertEquals(200, post("/product/detail", null).getStatusCodeValue());
        assertEquals(200, post("/cart/list", userToken).getStatusCodeValue());
        assertEquals(403, post("/cart/list", adminToken).getStatusCodeValue());
        assertEquals(403, post("/user/list", userToken).getStatusCodeValue());
        assertEquals(200, post("/user/list", adminToken).getStatusCodeValue());
    }
}
