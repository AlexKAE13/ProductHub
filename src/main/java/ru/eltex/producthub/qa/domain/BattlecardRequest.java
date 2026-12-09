package ru.eltex.producthub.qa.domain;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import ru.eltex.producthub.security.User;

/**
 * Заявка на battle card: менеджер с карточки SKU просит сравнение с вендором (Huawei) или конкретной моделью
 * (Huawei AirEngine 5761). Продакт видит заявку на карточке и задачей во входящих.
 */
@Entity
@Table(name = "battlecard_request")
public class BattlecardRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "sku_id", nullable = false)
    private Long skuId;

    @Column(length = 200)
    private String vendor;

    @Column(length = 200)
    private String model;

    @Column(name = "request_comment", length = 2000)
    private String comment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BattlecardRequestStatus status = BattlecardRequestStatus.NEW;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id")
    private User author;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "resolved_by")
    private User resolvedBy;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    @Column(length = 2000)
    private String resolution;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(nullable = false)
    private boolean deleted;

    protected BattlecardRequest() {
    }

    public BattlecardRequest(Long skuId, String vendor, String model, String comment, User author) {
        this.skuId = skuId;
        this.vendor = vendor;
        this.model = model;
        this.comment = comment;
        this.author = author;
        this.createdAt = LocalDateTime.now();
        this.updatedAt = this.createdAt;
    }

    /** С кем сравнение: "Huawei AirEngine 5761", "Huawei" или "AirEngine 5761". */
    public String target() {
        if (vendor == null) {
            return model;
        }
        return model == null ? vendor : vendor + " " + model;
    }

    public void resolve(BattlecardRequestStatus newStatus, String resolution, User by) {
        this.status = newStatus;
        this.resolution = resolution;
        this.resolvedBy = by;
        this.resolvedAt = LocalDateTime.now();
        this.updatedAt = this.resolvedAt;
    }

    public void markInProgress() {
        if (status == BattlecardRequestStatus.NEW) {
            status = BattlecardRequestStatus.IN_PROGRESS;
            updatedAt = LocalDateTime.now();
        }
    }

    public void markDeleted() {
        this.deleted = true;
        this.updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getSkuId() { return skuId; }
    public String getVendor() { return vendor; }
    public String getModel() { return model; }
    public String getComment() { return comment; }
    public BattlecardRequestStatus getStatus() { return status; }
    public User getAuthor() { return author; }
    public User getResolvedBy() { return resolvedBy; }
    public LocalDateTime getResolvedAt() { return resolvedAt; }
    public String getResolution() { return resolution; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public boolean isDeleted() { return deleted; }
}
