package com.store.security;

import com.qiuhongtao.constants.UserConstants;
import com.qiuhongtao.utils.MD5Util;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordServiceTest {

    private final PasswordService passwordService = new PasswordService();

    @Test
    void bcryptRoundTrip() {
        String hash = passwordService.encode("S3cure-Passw0rd!");
        assertTrue(hash.startsWith("$2"));
        assertFalse(passwordService.isLegacyHash(hash));
        assertTrue(passwordService.matches("S3cure-Passw0rd!", hash));
        assertFalse(passwordService.matches("wrong-password", hash));
    }

    @Test
    void legacyMd5StillVerifiesButIsMarkedLegacy() {
        String legacyHash = MD5Util.encode("old-password" + UserConstants.USER_SLAT);
        assertTrue(passwordService.isLegacyHash(legacyHash));
        assertTrue(passwordService.matches("old-password", legacyHash));
        assertFalse(passwordService.matches("other-password", legacyHash));
    }
}
