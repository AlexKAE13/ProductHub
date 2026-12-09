package ru.eltex.producthub.notify.web;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import ru.eltex.producthub.notify.domain.ObjectRef;
import ru.eltex.producthub.notify.service.NotificationService;
import ru.eltex.producthub.notify.service.SubscriptionService;
import ru.eltex.producthub.security.HubUserDetails;

/** Данные для шаблонов: счетчик в колокольчике и состояние кнопки подписки (как @taskCounter в меню). */
@Component("notificationUi")
public class NotificationUi {


    private final NotificationService notifications;
    private final SubscriptionService subscriptions;

    public NotificationUi(NotificationService notifications, SubscriptionService subscriptions) {
        this.notifications = notifications;
        this.subscriptions = subscriptions;
    }

    private static HubUserDetails user() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof HubUserDetails u && u.getId() != null ? u : null;
    }

    /** Непрочитанные уведомления текущего пользователя. */
    public long unread() {
        HubUserDetails u = user();
        return u == null ? 0 : notifications.unreadCount(u);
    }

    /** Подписан ли текущий пользователь на объект. */
    public boolean subscribed(String objectType, Long objectId) {
        HubUserDetails u = user();
        return u != null && objectId != null && subscriptions.isSubscribed(u, ObjectRef.of(objectType, objectId));
    }
}
