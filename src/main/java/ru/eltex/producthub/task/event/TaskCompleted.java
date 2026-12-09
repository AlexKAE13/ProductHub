package ru.eltex.producthub.task.event;

/** Событие: задачу перевели в "Готово". createdBy - логин автора задачи (SYSTEM для задач приложения). */
public record TaskCompleted(long taskId, String title, String createdBy, long actorId) {
}
