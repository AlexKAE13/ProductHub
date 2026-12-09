package ru.eltex.producthub.common;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {

    public static final String IMPORT_USER = "import";

    private final AuditLogRepository repository;
    private final ApplicationEventPublisher events;

    public AuditService(AuditLogRepository repository, ApplicationEventPublisher events) {
        this.repository = repository;
        this.events = events;
    }

    @Transactional
    public void record(String entityType, Long entityId, AuditAction action, String field, Object oldValue,
                       Object newValue, String userLogin, String note) {
        repository.save(new AuditLog(entityType, entityId, action, field, text(oldValue), text(newValue), userLogin,
                note, LocalDateTime.now()));
        events.publishEvent(new AuditRecorded(entityType, entityId, action, field, text(oldValue), text(newValue), userLogin, note));
    }

    /** Пишет запись только если значение действительно изменилось. Возвращает true, если запись сделана. */
    @Transactional
    public boolean recordChange(String entityType, Long entityId, AuditAction action, String field, Object oldValue,
                                Object newValue, String userLogin, String note) {
        if (Objects.equals(text(oldValue), text(newValue))) {
            return false;
        }
        record(entityType, entityId, action, field, oldValue, newValue, userLogin, note);
        return true;
    }

    @Transactional(readOnly = true)
    public List<AuditLog> history(String entityType, Long entityId, int limit) {
        return repository.findHistory(entityType, entityId, PageRequest.of(0, limit));
    }

    @Transactional(readOnly = true)
    public List<AuditLog> history(String entityType, Long entityId, int page, int size) {
        return repository.findHistory(entityType, entityId, PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public long count(String entityType, Long entityId) {
        return repository.countByEntityTypeAndEntityId(entityType, entityId);
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String s = value.toString();
        return s.isBlank() ? null : s;
    }
}
