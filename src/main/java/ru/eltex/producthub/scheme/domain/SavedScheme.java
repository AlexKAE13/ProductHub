package ru.eltex.producthub.scheme.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "saved_scheme")
public class SavedScheme {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private Long ownerId;

    @Column(name = "creation_key", nullable = false, length = 32, updatable = false)
    private String creationKey;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "graph_json", nullable = false, columnDefinition = "text")
    private String graphJson;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    @Column(nullable = false)
    private boolean deleted;

    protected SavedScheme() {
    }

    public SavedScheme(Long ownerId, String creationKey, String name, String graphJson, Instant now) {
        this.ownerId = ownerId;
        this.creationKey = creationKey;
        this.name = name;
        save(graphJson, now);
    }

    public void save(String graphJson, Instant now) {
        this.graphJson = graphJson;
        this.updatedAt = now;
    }

    public void rename(String name, Instant now) {
        this.name = name;
        this.updatedAt = now;
    }

    public void remove(Instant now) {
        this.deleted = true;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getGraphJson() {
        return graphJson;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }

    public boolean isDeleted() {
        return deleted;
    }
}
