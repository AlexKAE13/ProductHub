package ru.eltex.producthub.notify.service;

import java.util.Set;

import ru.eltex.producthub.notify.domain.NotificationType;
import ru.eltex.producthub.notify.domain.ObjectRef;

/**
 * Что произошло и кому сообщить. recipients - прямые получатели (исполнитель задачи и т.п.),
 * toSubscribers - добавить подписчиков объекта. Автор изменения (actorId) уведомление не получает.
 */
public record NotificationDraft(NotificationType type, ObjectRef object, String title, String summary, String url,
                                Long actorId, Set<Long> recipients, boolean toSubscribers) {

    public static NotificationDraft direct(NotificationType type, ObjectRef object, String title, String summary,
                                           String url, Long actorId, Set<Long> recipients) {
        return new NotificationDraft(type, object, title, summary, url, actorId, recipients, false);
    }

    public static NotificationDraft subscribers(NotificationType type, ObjectRef object, String title, String summary,
                                                String url, Long actorId) {
        return new NotificationDraft(type, object, title, summary, url, actorId, Set.of(), true);
    }
}
