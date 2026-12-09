package ru.eltex.producthub.notify.service;

import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Каждую ночь удаляет прочитанные уведомления старше срока хранения (по умолчанию 90 дней). */
@Component
public class NotificationCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(NotificationCleanupJob.class);

    private final NotificationService notifications;
    private final int keepDays;

    public NotificationCleanupJob(NotificationService notifications,
                                  @Value("${producthub.notifications.keep-read-days:90}") int keepDays) {
        this.notifications = notifications;
        this.keepDays = keepDays;
    }

    @Scheduled(cron = "${producthub.notifications.cleanup:0 30 3 * * *}")
    public int run() {
        int deleted = notifications.deleteReadBefore(LocalDateTime.now().minusDays(keepDays));
        if (deleted > 0) {
            log.info("Удалено прочитанных уведомлений старше {} дн.: {}", keepDays, deleted);
        }
        return deleted;
    }
}
