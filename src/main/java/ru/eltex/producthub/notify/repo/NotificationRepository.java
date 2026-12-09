package ru.eltex.producthub.notify.repo;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.notify.domain.Notification;
import ru.eltex.producthub.notify.domain.NotificationType;
import ru.eltex.producthub.notify.domain.ObjectRef;

/** Хранение уведомлений, подписок и настроек (таблицы notification*). */
@Repository
public class NotificationRepository {

    private static final RowMapper<Notification> NOTIFICATION = (rs, row) -> new Notification(rs.getLong("id"),
            type(rs.getString("type")), rs.getString("object_type"), rs.getObject("object_id", Long.class),
            rs.getString("title"), rs.getString("summary"), rs.getString("url"), rs.getString("actor_name"),
            rs.getObject("created_at", LocalDateTime.class), rs.getObject("read_at", LocalDateTime.class));

    private final JdbcClient db;

    public NotificationRepository(JdbcClient db) {
        this.db = db;
    }

    private static NotificationType type(String name) {
        try {
            return NotificationType.valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ уведомления

    public long insert(long recipient, NotificationType type, ObjectRef object, String title, String summary, String url,
                       Long actor, LocalDateTime at) {
        var keys = new GeneratedKeyHolder();
        db.sql("""
                        insert into notification (recipient_id, type, object_type, object_id, title, summary, url, actor_id, created_at)
                        values (:recipient, :type, :objectType, :objectId, :title, :summary, :url, :actor, :at)
                        """)
                .param("recipient", recipient).param("type", type.name())
                .param("objectType", object == null ? null : object.type())
                .param("objectId", object == null ? null : object.id())
                .param("title", title).param("summary", summary).param("url", url).param("actor", actor)
                .param("at", Timestamp.valueOf(at))
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    /** Непрочитанные получателя, без объектов недоступных ему модулей. */
    public long unreadCount(long recipient, List<String> hidden) {
        return db.sql("select count(*) from notification where recipient_id = :r and read_at is null" + hidden(hidden, "object_type"))
                .param("r", recipient).params(hiddenParams(hidden)).query(Long.class).single();
    }

    public List<Notification> list(long recipient, boolean unreadOnly, List<String> hidden, int offset, int limit) {
        return db.sql("""
                        select n.*, u.full_name actor_name from notification n left join app_user u on u.id = n.actor_id
                        where n.recipient_id = :r""" + (unreadOnly ? " and n.read_at is null" : "") + hidden(hidden, "n.object_type")
                        + " order by n.id desc limit :limit offset :offset")
                .param("r", recipient).params(hiddenParams(hidden)).param("limit", limit).param("offset", offset)
                .query(NOTIFICATION).list();
    }

    public long count(long recipient, boolean unreadOnly, List<String> hidden) {
        return db.sql("select count(*) from notification where recipient_id = :r"
                        + (unreadOnly ? " and read_at is null" : "") + hidden(hidden, "object_type"))
                .param("r", recipient).params(hiddenParams(hidden)).query(Long.class).single();
    }

    /** Скрывает объекты недоступных пользователю модулей (например, CRM без роли продаж). */
    private static String hidden(List<String> prefixes, String column) {
        StringBuilder sql = new StringBuilder();
        for (int i = 0; i < prefixes.size(); i++) {
            sql.append(" and (").append(column).append(" is null or ").append(column).append(" not like :hidden").append(i).append(")");
        }
        return sql.toString();
    }

    private static Map<String, Object> hiddenParams(List<String> prefixes) {
        Map<String, Object> params = new HashMap<>();
        for (int i = 0; i < prefixes.size(); i++) {
            params.put("hidden" + i, prefixes.get(i) + "%");
        }
        return params;
    }

    public Optional<Notification> find(long recipient, long id) {
        return db.sql("""
                        select n.*, u.full_name actor_name from notification n left join app_user u on u.id = n.actor_id
                        where n.recipient_id = :r and n.id = :id
                        """).param("r", recipient).param("id", id).query(NOTIFICATION).optional();
    }

    public int markRead(long recipient, long id, LocalDateTime at) {
        return db.sql("update notification set read_at = :at where recipient_id = :r and id = :id and read_at is null")
                .param("at", Timestamp.valueOf(at)).param("r", recipient).param("id", id).update();
    }

    public int markAllRead(long recipient, LocalDateTime at) {
        return db.sql("update notification set read_at = :at where recipient_id = :r and read_at is null")
                .param("at", Timestamp.valueOf(at)).param("r", recipient).update();
    }

    public int deleteReadBefore(LocalDateTime before) {
        return db.sql("delete from notification where read_at is not null and read_at < :before")
                .param("before", Timestamp.valueOf(before)).update();
    }

    // ------------------------------------------------------------------ подписки

    public Optional<Boolean> subscription(long user, ObjectRef object) {
        return db.sql("select active from notification_subscription where user_id = :u and object_type = :t and object_id = :id")
                .param("u", user).param("t", object.type()).param("id", object.id()).query(Boolean.class).optional();
    }

    /** Ставит или снимает подписку явно (кнопка на карточке). */
    public void setSubscription(long user, ObjectRef object, boolean active, LocalDateTime at) {
        int updated = db.sql("""
                        update notification_subscription set active = :active, manual = true
                        where user_id = :u and object_type = :t and object_id = :id
                        """)
                .param("active", active).param("u", user).param("t", object.type()).param("id", object.id()).update();
        if (updated == 0) {
            insertSubscription(user, object, active, true, at);
        }
    }

    /** Автоподписка: только если записи нет (явная отписка сохраняется). Возвращает true, если подписка появилась. */
    public boolean autoSubscribe(long user, ObjectRef object, LocalDateTime at) {
        if (subscription(user, object).isPresent()) {
            return false;
        }
        insertSubscription(user, object, true, false, at);
        return true;
    }

    private void insertSubscription(long user, ObjectRef object, boolean active, boolean manual, LocalDateTime at) {
        db.sql("""
                        insert into notification_subscription (user_id, object_type, object_id, active, manual, created_at)
                        values (:u, :t, :id, :active, :manual, :at)
                        """)
                .param("u", user).param("t", object.type()).param("id", object.id()).param("active", active)
                .param("manual", manual).param("at", Timestamp.valueOf(at)).update();
    }

    public Set<Long> subscribers(ObjectRef object) {
        return db.sql("""
                        select s.user_id from notification_subscription s join app_user u on u.id = s.user_id
                        where s.object_type = :t and s.object_id = :id and s.active = true and u.active = true
                        """).param("t", object.type()).param("id", object.id()).query(Long.class).set();
    }

    public record SubscriptionRow(String objectType, long objectId, boolean manual, LocalDateTime createdAt) {
    }

    public List<SubscriptionRow> subscriptions(long user, int limit) {
        return db.sql("""
                        select object_type, object_id, manual, created_at from notification_subscription
                        where user_id = :u and active = true order by created_at desc, object_id desc limit :limit
                        """).param("u", user).param("limit", limit)
                .query((rs, row) -> new SubscriptionRow(rs.getString("object_type"), rs.getLong("object_id"),
                        rs.getBoolean("manual"), rs.getObject("created_at", LocalDateTime.class))).list();
    }

    // ------------------------------------------------------------------ настройки и получатели

    /** Явные настройки пользователя (тип - включен). */
    public Map<NotificationType, Boolean> preferences(long user) {
        Map<NotificationType, Boolean> result = new HashMap<>();
        db.sql("select type, enabled from notification_preference where user_id = :u").param("u", user)
                .query((rs, row) -> {
                    NotificationType t = type(rs.getString("type"));
                    if (t != null) {
                        result.put(t, rs.getBoolean("enabled"));
                    }
                    return null;
                }).list();
        return result;
    }

    public void savePreference(long user, NotificationType type, boolean enabled) {
        db.sql("delete from notification_preference where user_id = :u and type = :t")
                .param("u", user).param("t", type.name()).update();
        if (enabled != type.enabledByDefault()) {
            db.sql("insert into notification_preference (user_id, type, enabled) values (:u, :t, :e)")
                    .param("u", user).param("t", type.name()).param("e", enabled).update();
        }
    }

    /** Из кандидатов оставляет активных пользователей, у которых этот тип включен. */
    public Set<Long> acceptingRecipients(Collection<Long> candidates, NotificationType type) {
        if (candidates.isEmpty()) {
            return Set.of();
        }
        List<Long> active = db.sql("select id from app_user where active = true and id in (:ids)")
                .param("ids", candidates).query(Long.class).list();
        if (active.isEmpty()) {
            return Set.of();
        }
        Map<Long, Boolean> explicit = new HashMap<>();
        db.sql("select user_id, enabled from notification_preference where type = :t and user_id in (:ids)")
                .param("t", type.name()).param("ids", active)
                .query((rs, row) -> explicit.put(rs.getLong("user_id"), rs.getBoolean("enabled"))).list();
        return active.stream().filter(id -> explicit.getOrDefault(id, type.enabledByDefault()))
                .collect(Collectors.toSet());
    }

    public Optional<Long> userId(String login) {
        return db.sql("select id from app_user where login = :l").param("l", login).query(Long.class).optional();
    }
}
