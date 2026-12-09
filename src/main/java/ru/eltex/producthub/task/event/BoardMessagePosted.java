package ru.eltex.producthub.task.event;

import java.util.Set;

/** Событие: новое сообщение в общем чате доски. members - участники доски. */
public record BoardMessagePosted(long boardId, String boardName, long authorId, String text, Set<Long> members) {
}
