package ru.eltex.producthub.notify.domain;

import java.time.LocalDateTime;

/** Активная подписка пользователя на объект, для списка "Мои подписки". */
public record Subscription(String objectType, long objectId, String label, String url, boolean manual,
                           LocalDateTime createdAt) {
}
