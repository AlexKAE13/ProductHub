package ru.eltex.producthub.qa.event;

/** Событие: заявку на battle card выполнили или отклонили. Связанная задача закрывается. */
public record BattlecardRequestResolved(Long requestId) {
}
