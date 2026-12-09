package ru.eltex.producthub.task.domain;

/** К чему относится задача. */
public enum RelatedType {
    SKU, ARTIFACT, FIRMWARE, QUESTION, CASE,
    /** Заявка на battle card (battlecard_request). */
    BC_REQUEST
}
