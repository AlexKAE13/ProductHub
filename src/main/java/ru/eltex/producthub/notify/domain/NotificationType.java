package ru.eltex.producthub.notify.domain;

/**
 * Типы уведомлений. Каждый тип можно выключить в настройках; enabledByDefault задает значение для тех, кто
 * настройку не менял. Подпись типа в интерфейсе: notify.type.<ИМЯ> в messages_ru.properties.
 */
public enum NotificationType {

    /** Вам назначили задачу (вручную, переназначением или системным триггером, в том числе заявка на battle card). */
    TASK_ASSIGNED(Group.TASKS, true),
    /** Новое сообщение в обсуждении карточки, где вы исполнитель или автор. */
    TASK_COMMENT(Group.TASKS, true),
    /** Задача, которую вы поставили, выполнена. */
    TASK_DONE(Group.TASKS, true),
    /** Новое сообщение в общем чате доски. По умолчанию выключено: чат и так виден на доске. */
    BOARD_CHAT(Group.TASKS, false),
    /** Ваша заявка на battle card выполнена или отклонена. */
    BATTLECARD_RESOLVED(Group.KNOWLEDGE, true),
    /** Сделка, на которую вы подписаны: стадия, пауза, закрытие. */
    CRM_DEAL_STAGE(Group.CRM, true),
    /** Сделка, на которую вы подписаны: ответственный, сумма, команда, участники, КП и прочие правки. */
    CRM_DEAL_CHANGED(Group.CRM, true),
    /** Сделка, на которую вы подписаны: заметка, звонок, встреча, пилот, тендер. */
    CRM_DEAL_COMMENT(Group.CRM, true),
    /** Вам поставили задачу по сделке. */
    CRM_TASK_ASSIGNED(Group.CRM, true),
    /** Компания, на которую вы подписаны: реквизиты, контакты, площадки, ответственные. */
    CRM_COMPANY_CHANGED(Group.CRM, true);

    public enum Group { TASKS, KNOWLEDGE, CRM }

    private final Group group;
    private final boolean enabledByDefault;

    NotificationType(Group group, boolean enabledByDefault) {
        this.group = group;
        this.enabledByDefault = enabledByDefault;
    }

    public Group group() {
        return group;
    }

    public boolean enabledByDefault() {
        return enabledByDefault;
    }
}
