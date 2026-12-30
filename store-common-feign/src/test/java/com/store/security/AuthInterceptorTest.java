package com.store.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthInterceptorTest {

    private AuthInterceptor interceptor() {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "01234567890123456789012345678901");
        ReflectionTestUtils.setField(jwtUtil, "expireHours", 24L);
        jwtUtil.init();
        return new AuthInterceptor(jwtUtil);
    }

    private MockHttpServletRequest request(String method, String uri, String token) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        if (token != null) {
            request.addHeader("Authorization", "Bearer " + token);
        }
        return request;
    }

    @Test
    void publicEndpointPassesWithoutToken() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor().preHandle(request("POST", "/product/detail", null), response, null);
        assertTrue(allowed);
    }

    @Test
    void protectedEndpointRejectsMissingTokenWith401() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor().preHandle(request("POST", "/cart/list", null), response, null);
        assertFalse(allowed);
        assertEquals(401, response.getStatus());
    }

    @Test
    void userTokenCannotCallAdminEndpoint() throws Exception {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "01234567890123456789012345678901");
        ReflectionTestUtils.setField(jwtUtil, "expireHours", 24L);
        jwtUtil.init();
        String userToken = jwtUtil.createToken(1, "consumer", Roles.USER);
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor().preHandle(request("POST", "/product/save", userToken), response, null);
        assertFalse(allowed);
        assertEquals(403, response.getStatus());
    }

    @Test
    void adminTokenCanCallAdminEndpointAndCarriesIdentity() throws Exception {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "01234567890123456789012345678901");
        ReflectionTestUtils.setField(jwtUtil, "expireHours", 24L);
        jwtUtil.init();
        String adminToken = jwtUtil.createToken(99, "admin", Roles.ADMIN);
        MockHttpServletRequest request = request("POST", "/product/save", adminToken);
        boolean allowed = interceptor().preHandle(request, new MockHttpServletResponse(), null);
        assertTrue(allowed);
        assertEquals(99, request.getAttribute(AuthContext.ATTR_USER_ID));
        assertEquals(Roles.ADMIN, request.getAttribute(AuthContext.ATTR_ROLE));
    }

    @Test
    void adminTokenCannotCallConsumerOnlyEndpoint() throws Exception {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "01234567890123456789012345678901");
        ReflectionTestUtils.setField(jwtUtil, "expireHours", 24L);
        jwtUtil.init();
        String adminToken = jwtUtil.createToken(99, "admin", Roles.ADMIN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = interceptor().preHandle(request("POST", "/order/save", adminToken), response, null);
        assertFalse(allowed);
        assertEquals(403, response.getStatus());
    }

    @Test
    void bearerSchemeIsCaseInsensitive() throws Exception {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "01234567890123456789012345678901");
        ReflectionTestUtils.setField(jwtUtil, "expireHours", 24L);
        jwtUtil.init();
        String userToken = jwtUtil.createToken(5, "bob", Roles.USER);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/cart/list");
        request.addHeader("Authorization", "bearer " + userToken);
        boolean allowed = interceptor().preHandle(request, new MockHttpServletResponse(), null);
        assertTrue(allowed);
        assertNotNull(request.getAttribute(AuthContext.ATTR_USER_ID));
    }
}
