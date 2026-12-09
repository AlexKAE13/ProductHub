package ru.eltex.producthub.crm.event;

import ru.eltex.producthub.crm.domain.DealData.EventKind;

/** Событие: в сделке что-то произошло (то же, что пишется в историю сделки). */
public record DealChanged(long dealId, EventKind kind, long actorId, String details, String before, String after) {
}
