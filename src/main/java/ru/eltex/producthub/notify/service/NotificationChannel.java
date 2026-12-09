package ru.eltex.producthub.notify.service;

import java.util.List;

/**
 * Внешний канал доставки (почта, Telegram и т.п.). Сейчас реализаций нет: уведомления видны только в приложении.
 * Чтобы добавить канал, достаточно объявить бин с этим интерфейсом: он получит уже сохраненные уведомления
 * после фиксации транзакции (настройки и права к этому моменту учтены).
 */
public interface NotificationChannel {

    void deliver(List<Delivered> notifications);

    /** Сохраненное уведомление для внешней доставки. */
    record Delivered(long id, long recipientId, String type, String title, String summary, String url) {
    }
}
