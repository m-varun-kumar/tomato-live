
package com.tomatolive.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

@Entity
@org.hibernate.annotations.DynamicUpdate
public class Rider {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private Double latitude;

    private Double longitude;

    private Boolean available;

    private Integer capacity;

    private Integer activeOrders;

    // Time of the last location ping.
    private java.time.LocalDateTime lastSeenAt;

    public java.time.LocalDateTime getLastSeenAt() {
        return lastSeenAt;
    }

    public void setLastSeenAt(java.time.LocalDateTime lastSeenAt) {
        this.lastSeenAt = lastSeenAt;
    }

    public Rider() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Double getLatitude() {
        return latitude;
    }

    public void setLatitude(Double latitude) {
        this.latitude = latitude;
    }

    public Double getLongitude() {
        return longitude;
    }

    public void setLongitude(Double longitude) {
        this.longitude = longitude;
    }

    public Boolean getAvailable() {
        return available;
    }

    public void setAvailable(Boolean available) {
        this.available = available;
    }

    public Integer getCapacity() {
        return capacity;
    }

    public void setCapacity(Integer capacity) {
        this.capacity = capacity;
    }

    public Integer getActiveOrders() {
        return activeOrders;
    }

    public void setActiveOrders(Integer activeOrders) {
        this.activeOrders = activeOrders;
    }
}
