package ru.eltex.producthub.notify.service;

import java.util.Optional;
import java.util.Set;

/**
 * Точка расширения для модулей, чьи объекты можно отслеживать (сейчас CRM: сделки и компании).
 * Модуль сам решает, кто видит объект, кто за него отвечает и куда вести ссылку; модуль уведомлений
 * о внутреннем устройстве CRM ничего не знает.
 */
public interface NotificationObjects {

    /** Общий префикс типов объектов модуля (например, "CRM_"). */
    String typePrefix();

    /** Открыт ли модуль текущему пользователю. Если нет, его уведомления не показываются (роль могли снять). */
    boolean availableToCurrentUser();

    /** Обслуживает ли реализация этот тип объекта (ObjectRef.type). */
    boolean supports(String objectType);

    /** Видит ли пользователь объект сейчас. Уведомление и подписка без доступа не создаются. */
    boolean canSee(long userId, String objectType, long objectId);

    /** Название объекта для заголовка уведомления, пусто - объекта нет или он удален. */
    Optional<String> label(String objectType, long objectId);

    /** Ссылка на карточку объекта. */
    String url(String objectType, long objectId);

    /** Кто отвечает за объект (ответственный, команда): подписываются автоматически, если сами не отписались. */
    Set<Long> responsible(String objectType, long objectId);
}
