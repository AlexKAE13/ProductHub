package ru.eltex.producthub.qa.domain;

/** Статус заявки на battle card. */
public enum BattlecardRequestStatus {
    NEW, IN_PROGRESS, DONE, REJECTED;

    public boolean isOpen() {
        return this == NEW || this == IN_PROGRESS;
    }
}
