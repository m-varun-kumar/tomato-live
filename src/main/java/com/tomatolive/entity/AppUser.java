package com.tomatolive.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "app_users")
public class AppUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String username;

    private String passwordHash;
    private String role;
    private String subjectId;

    public AppUser() {
    }

    public AppUser(String username, String passwordHash, String role, String subjectId) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.role = role;
        this.subjectId = subjectId;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getRole() {
        return role;
    }

    public String getSubjectId() {
        return subjectId;
    }
}
