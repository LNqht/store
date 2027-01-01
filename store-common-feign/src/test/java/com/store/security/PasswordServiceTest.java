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
    void legacyMd5WithLeadingZeroHashStillVerifies() {
        // 种子管理员 admin123 的 MD5 以 0 开头：0532CD23C0816D6118D35323BFF58A52
        // MD5Util 用 BigInteger 转十六进制会丢掉前导 0，必须补齐后才能比较。
        assertTrue(passwordService.matches("admin123", "0532CD23C0816D6118D35323BFF58A52"));
        assertFalse(passwordService.matches("admin124", "0532CD23C0816D6118D35323BFF58A52"));
    }

    @Test
    void legacyMd5StillVerifiesButIsMarkedLegacy() {
        String legacyHash = MD5Util.encode("old-password" + UserConstants.USER_SLAT);
        assertTrue(passwordService.isLegacyHash(legacyHash));
        assertTrue(passwordService.matches("old-password", legacyHash));
        assertFalse(passwordService.matches("other-password", legacyHash));
    }
}
