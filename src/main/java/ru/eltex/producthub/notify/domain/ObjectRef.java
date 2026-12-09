package ru.eltex.producthub.notify.domain;

/** Объект, к которому относится уведомление или подписка: тип (CRM_DEAL, CRM_COMPANY, TASK, BOARD, SKU) и id. */
public record ObjectRef(String type, long id) {

    public static final String CRM_DEAL = "CRM_DEAL";
    public static final String CRM_COMPANY = "CRM_COMPANY";
    public static final String TASK = "TASK";
    public static final String BOARD = "BOARD";
    public static final String SKU = "SKU";

    public static ObjectRef of(String type, long id) {
        return new ObjectRef(type, id);
    }
}
