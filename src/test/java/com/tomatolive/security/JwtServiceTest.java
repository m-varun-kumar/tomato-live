package com.tomatolive.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private final JwtService jwt = new JwtService("test-secret-for-unit-tests");

    @Test
    void validTokenKeepsIdAndRole() {
        var user = jwt.verify(jwt.issue("5", "RIDER"));
        assertEquals("5", user.id());
        assertEquals("RIDER", user.role());
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        String forged = new JwtService("another-secret").issue("5", "ADMIN");
        assertNull(jwt.verify(forged));
        assertNull(jwt.verify("not-a-token"));
    }
}
