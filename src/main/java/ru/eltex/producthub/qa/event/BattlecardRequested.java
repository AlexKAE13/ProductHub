package ru.eltex.producthub.qa.event;

/** Событие: менеджер запросил battle card для SKU. Владелец SKU получает задачу. */
public record BattlecardRequested(Long requestId) {
}
