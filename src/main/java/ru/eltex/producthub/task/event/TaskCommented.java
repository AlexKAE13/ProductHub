package ru.eltex.producthub.task.event;

import java.util.Set;

/** Событие: новое сообщение в обсуждении карточки. participants - исполнитель и автор карточки. */
public record TaskCommented(long taskId, String title, long authorId, String text, Set<Long> participants) {
}
