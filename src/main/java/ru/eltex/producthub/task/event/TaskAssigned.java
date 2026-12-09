package ru.eltex.producthub.task.event;

/** Событие: задачу назначили исполнителю (создание или переназначение). actorId пусто - назначило приложение. */
public record TaskAssigned(long taskId, String title, long assigneeId, Long actorId) {
}
