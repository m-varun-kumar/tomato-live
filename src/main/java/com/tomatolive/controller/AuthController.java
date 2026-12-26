package com.tomatolive.controller;

import com.tomatolive.entity.AppUser;
import com.tomatolive.entity.Rider;
import com.tomatolive.repository.AppUserRepository;
import com.tomatolive.security.JwtService;
import com.tomatolive.service.RiderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AppUserRepository users;
    private final RiderService riderService;
    private final JwtService jwt;

    @Value("${admin.password:}")
    private String adminPassword;

    public AuthController(AppUserRepository users, RiderService riderService, JwtService jwt) {
        this.users = users;
        this.riderService = riderService;
        this.jwt = jwt;
    }

    public record RegisterRequest(String username, String password, String role,
                                  Double latitude, Double longitude) {
    }

    @PostMapping("/register")
    public Map<String, String> register(@RequestBody RegisterRequest r) {
        if (r.username() == null || r.username().isBlank() || r.username().equals("admin")
                || r.password() == null || r.password().length() < 8 || r.role() == null) {
            throw new IllegalArgumentException(
                    "username, role and a password of at least 8 characters are required");
        }
        String role = r.role().toUpperCase();
        if (!role.equals("CUSTOMER") && !role.equals("RESTAURANT") && !role.equals("RIDER")) {
            throw new IllegalArgumentException("role must be CUSTOMER, RESTAURANT or RIDER");
        }
        if (users.findByUsername(r.username()).isPresent()) {
            throw new IllegalStateException("Username is already taken");
        }

        String subject = UUID.randomUUID().toString();
        if (role.equals("RIDER")) {
            if (r.latitude() == null || r.longitude() == null
                    || Math.abs(r.latitude()) > 90 || Math.abs(r.longitude()) > 180) {
                throw new IllegalArgumentException("A rider needs a valid latitude and longitude");
            }
            Rider rider = new Rider();
            rider.setName(r.username());
            rider.setLatitude(r.latitude());
            rider.setLongitude(r.longitude());
            rider.setCapacity(2);
            subject = String.valueOf(riderService.createRider(rider).getId());
        }

        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        String stored = Base64.getEncoder().encodeToString(salt) + ":" + hash(r.password(), salt);
        users.save(new AppUser(r.username(), stored, role, subject));
        return Map.of("id", subject, "role", role, "token", jwt.issue(subject, role));
    }

    @PostMapping("/login")
    public Map<String, String> login(@RequestBody Map<String, String> r) {
        String username = r.getOrDefault("username", "");
        String password = r.getOrDefault("password", "");

        if (username.equals("admin") && !adminPassword.isBlank()
                && MessageDigest.isEqual(password.getBytes(), adminPassword.getBytes())) {
            return Map.of("id", "admin", "role", "ADMIN", "token", jwt.issue("admin", "ADMIN"));
        }

        AppUser user = users.findByUsername(username).orElse(null);
        if (user != null) {
            String[] parts = user.getPasswordHash().split(":");
            if (MessageDigest.isEqual(parts[1].getBytes(),
                    hash(password, Base64.getDecoder().decode(parts[0])).getBytes())) {
                return Map.of("id", user.getSubjectId(), "role", user.getRole(),
                        "token", jwt.issue(user.getSubjectId(), user.getRole()));
            }
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong username or password");
    }

    private String hash(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 120_000, 256);
            return Base64.getEncoder().encodeToString(SecretKeyFactory
                    .getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded());
        } catch (Exception e) {
            throw new IllegalStateException("Could not process password");
        }
    }
}
