package ru.eltex.producthub.crm.event;

/** Событие: по сделке поставили задачу исполнителю. */
public record DealTaskAssigned(long dealId, long taskId, String title, long assigneeId, long actorId) {
}
