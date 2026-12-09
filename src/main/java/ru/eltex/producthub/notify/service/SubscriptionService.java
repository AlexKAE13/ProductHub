package ru.eltex.producthub.notify.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.notify.domain.ObjectRef;
import ru.eltex.producthub.notify.domain.Subscription;
import ru.eltex.producthub.notify.repo.NotificationRepository;
import ru.eltex.producthub.security.HubUserDetails;

/**
 * Подписки на изменения объектов (сделки и компании CRM). Ответственные и создатель подписываются автоматически;
 * явная отписка запоминается, и автоподписка ее не отменяет. Подписаться можно только на объект, который видишь.
 */
@Service
public class SubscriptionService {

    private static final int LIST_LIMIT = 200;

    private final NotificationRepository repo;
    private final NotificationService notifications;

    public SubscriptionService(NotificationRepository repo, NotificationService notifications) {
        this.repo = repo;
        this.notifications = notifications;
    }

    private NotificationObjects require(HubUserDetails user, ObjectRef object) {
        NotificationObjects owner = notifications.owner(object.type())
                .orElseThrow(() -> new AccessDeniedException("На объекты этого типа подписаться нельзя"));
        if (!owner.availableToCurrentUser() || !owner.canSee(user.getId(), object.type(), object.id())) {
            throw new AccessDeniedException("Объект недоступен");
        }
        return owner;
    }

    /** Поддерживается ли подписка на объекты этого типа (кнопка на карточке). */
    public boolean supports(String objectType) {
        return notifications.owner(objectType).isPresent();
    }

    @Transactional(readOnly = true)
    public boolean isSubscribed(HubUserDetails user, ObjectRef object) {
        return repo.subscription(user.getId(), object).orElse(false);
    }

    /** Явная подписка или отписка. Возвращает новое состояние. */
    @Transactional
    public boolean set(HubUserDetails user, ObjectRef object, boolean subscribe) {
        require(user, object);
        try {
            repo.setSubscription(user.getId(), object, subscribe, LocalDateTime.now());
        } catch (DuplicateKeyException e) {
            // параллельный запрос уже создал запись: повторяем как обновление
            repo.setSubscription(user.getId(), object, subscribe, LocalDateTime.now());
        }
        return subscribe;
    }

    /** Автоподписка (ответственный, создатель, участник команды). Явная отписка сохраняется. */
    @Transactional
    public void autoSubscribe(long userId, ObjectRef object) {
        try {
            repo.autoSubscribe(userId, object, LocalDateTime.now());
        } catch (DuplicateKeyException ignored) {
            // запись уже есть
        }
    }

    /** Автоподписка всех, кто отвечает за объект. */
    @Transactional
    public void autoSubscribeResponsible(ObjectRef object) {
        notifications.owner(object.type()).ifPresent(owner ->
                owner.responsible(object.type(), object.id()).forEach(id -> autoSubscribe(id, object)));
    }

    /** Ссылка на карточку объекта (после подписки без JS). */
    public String urlOf(ObjectRef object) {
        return notifications.owner(object.type()).map(o -> o.url(object.type(), object.id())).orElse("/notifications/settings");
    }

    /** Активные подписки пользователя на доступные ему объекты. */
    @Transactional(readOnly = true)
    public List<Subscription> mine(HubUserDetails user) {
        List<Subscription> result = new ArrayList<>();
        for (var row : repo.subscriptions(user.getId(), LIST_LIMIT)) {
            Optional<NotificationObjects> owner = notifications.owner(row.objectType());
            if (owner.isEmpty() || !owner.get().availableToCurrentUser()) {
                continue;
            }
            owner.get().label(row.objectType(), row.objectId())
                    .filter(label -> owner.get().canSee(user.getId(), row.objectType(), row.objectId()))
                    .ifPresent(label -> result.add(new Subscription(row.objectType(), row.objectId(), label,
                            owner.get().url(row.objectType(), row.objectId()), row.manual(), row.createdAt())));
        }
        return result;
    }
}
