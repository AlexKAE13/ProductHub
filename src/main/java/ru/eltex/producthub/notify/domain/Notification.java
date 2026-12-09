package ru.eltex.producthub.notify.domain;

import java.time.LocalDateTime;

/** Уведомление для списка и колокольчика. */
public record Notification(long id, NotificationType type, String objectType, Long objectId, String title, String summary,
                           String url, String actorName, LocalDateTime createdAt, LocalDateTime readAt) {

    public boolean unread() {
        return readAt == null;
    }
}
