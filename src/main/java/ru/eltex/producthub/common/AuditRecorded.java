package ru.eltex.producthub.common;

/** Событие: в журнал изменений добавлена запись. Слушатели (уведомления) смотрят на нужные им типы объектов. */
public record AuditRecorded(String entityType, Long entityId, AuditAction action, String field, String oldValue,
                            String newValue, String userLogin, String note) {
}
