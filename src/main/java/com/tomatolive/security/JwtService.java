package com.tomatolive.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

// Small HS256 JSON Web Token implementation.
@Service
public class JwtService {

    public record Principal(String id, String role) {
    }

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private final ObjectMapper mapper = new ObjectMapper();
    private final byte[] key;

    public JwtService(@Value("${jwt.secret:}") String secret) {
        if (secret.isBlank()) {
            key = new byte[32];
            new SecureRandom().nextBytes(key);
        } else {
            key = secret.getBytes(StandardCharsets.UTF_8);
        }
    }

    public String issue(String id, String role) {
        try {
            String header = encode(mapper.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
            String claims = encode(mapper.writeValueAsBytes(Map.of(
                    "sub", id, "role", role,
                    "exp", Instant.now().plusSeconds(86400).getEpochSecond())));
            return header + "." + claims + "." + encode(sign(header + "." + claims));
        } catch (Exception e) {
            throw new IllegalStateException("Could not create token");
        }
    }

    // Returns null for a forged, malformed or expired token.
    public Principal verify(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3 || !MessageDigest.isEqual(
                    sign(parts[0] + "." + parts[1]),
                    Base64.getUrlDecoder().decode(parts[2]))) {
                return null;
            }
            JsonNode claims = mapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
            if (claims.path("exp").asLong() < Instant.now().getEpochSecond()) {
                return null;
            }
            return new Principal(claims.path("sub").asText(), claims.path("role").asText());
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] sign(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private String encode(byte[] bytes) {
        return ENCODER.encodeToString(bytes);
    }
}
