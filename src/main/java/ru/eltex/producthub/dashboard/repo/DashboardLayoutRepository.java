package ru.eltex.producthub.dashboard.repo;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Раскладка дашборда пользователя и скрытые подсказки. */
@Repository
public class DashboardLayoutRepository {

    private final JdbcTemplate jdbc;

    public DashboardLayoutRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<String> layout(long user) {
        List<String> rows = jdbc.queryForList("select widgets from dashboard_layout where user_id = ?", String.class, user);
        return rows.stream().findFirst();
    }

    public void save(long user, String widgets) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        int updated = jdbc.update("update dashboard_layout set widgets = ?, updated_at = ? where user_id = ?", widgets, now, user);
        if (updated == 0) {
            jdbc.update("insert into dashboard_layout (user_id, widgets, updated_at) values (?, ?, ?)", user, widgets, now);
        }
    }

    public void reset(long user) {
        jdbc.update("delete from dashboard_layout where user_id = ?", user);
    }

    /** Ключи подсказок, которые пользователь скрыл и срок скрытия еще не прошел. */
    public Set<String> hiddenTips(long user, LocalDateTime now) {
        return new HashSet<>(jdbc.queryForList("select tip_key from dashboard_tip_hidden where user_id = ? and hidden_until > ?",
                String.class, user, Timestamp.valueOf(now)));
    }

    public void hideTip(long user, String key, LocalDateTime until) {
        int updated = jdbc.update("update dashboard_tip_hidden set hidden_until = ? where user_id = ? and tip_key = ?",
                Timestamp.valueOf(until), user, key);
        if (updated == 0) {
            jdbc.update("insert into dashboard_tip_hidden (user_id, tip_key, hidden_until) values (?, ?, ?)", user, key,
                    Timestamp.valueOf(until));
        }
    }
}
