package ru.eltex.producthub.dashboard.repo;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Цифры базы знаний, задач и вопросов для виджетов, которых нет в общей сводке DashboardService. */
@Repository
public class DashboardCatalogQueries {

    private final JdbcTemplate jdbc;

    public DashboardCatalogQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record ArtifactRow(long id, String title, LocalDate date) {
    }

    public record SkuRequest(String model, String vendor, String vendorModel, String status, String author) {
    }

    public record TaskRow(long id, String title, String status, LocalDate due) {
    }

    public record QuestionRow(long id, String text, String status) {
    }

    public record OpenQuestion(long id, String text, LocalDate date) {
    }

    /** Открытые вопросы по SKU владельца (owner пуст - все): сначала самые старые. */
    public List<OpenQuestion> openQuestions(Long owner, int limit) {
        List<Object> args = new ArrayList<>();
        if (owner != null) {
            args.add(owner);
        }
        return jdbc.query("""
                        select q.id, q.question_text, q.created_at from question q left join sku s on q.target_type = 'SKU' and s.id = q.target_id
                        where q.kind = 'QUESTION' and q.status in ('NEW', 'IN_PROGRESS')
                        """ + (owner == null ? "" : " and exists (select 1 from sku_owner so where so.sku_id = s.id and so.user_id = ?)")
                        + " order by q.created_at, q.id limit " + limit,
                (rs, i) -> new OpenQuestion(rs.getLong("id"), rs.getString("question_text"),
                        rs.getTimestamp("created_at").toLocalDateTime().toLocalDate()), args.toArray());
    }

    public record OwnerQuality(long userId, String name, long skus, double completeness, long staleArtifacts, long openQuestions) {
    }

    /** Материалы, у которых срок ревью наступит в ближайшие дни. owner пуст - по всем. */
    public List<ArtifactRow> reviewSoon(Long owner, LocalDateTime now, LocalDateTime through, int limit) {
        List<Object> args = new ArrayList<>(List.of(Timestamp.valueOf(now), Timestamp.valueOf(through)));
        if (owner != null) {
            args.add(owner);
        }
        return jdbc.query("select id, title, review_due_at from artifact where deleted = false and review_due_at >= ? and review_due_at < ?"
                        + (owner == null ? "" : " and owner_id = ?") + " order by review_due_at, id limit " + limit,
                (rs, i) -> new ArtifactRow(rs.getLong("id"), rs.getString("title"),
                        rs.getTimestamp("review_due_at").toLocalDateTime().toLocalDate()), args.toArray());
    }

    public long reviewSoonCount(Long owner, LocalDateTime now, LocalDateTime through) {
        List<Object> args = new ArrayList<>(List.of(Timestamp.valueOf(now), Timestamp.valueOf(through)));
        if (owner != null) {
            args.add(owner);
        }
        return jdbc.queryForObject("select count(*) from artifact where deleted = false and review_due_at >= ? and review_due_at < ?"
                + (owner == null ? "" : " and owner_id = ?"), Long.class, args.toArray());
    }

    /** Открытые заявки на battle card по SKU, где пользователь владелец или совладелец. */
    public List<SkuRequest> battlecardsTo(long owner, int limit) {
        return jdbc.query("""
                        select s.model, b.vendor, b.model vendor_model, b.status, u.full_name
                        from battlecard_request b join sku s on s.id = b.sku_id join app_user u on u.id = b.author_id
                        where b.deleted = false and b.status in ('NEW', 'IN_PROGRESS') and s.deleted = false
                          and exists (select 1 from sku_owner so where so.sku_id = s.id and so.user_id = ?)
                        order by b.created_at, b.id limit """ + " " + limit,
                (rs, i) -> new SkuRequest(rs.getString("model"), rs.getString("vendor"), rs.getString("vendor_model"),
                        rs.getString("status"), rs.getString("full_name")), owner);
    }

    public long battlecardsToCount(long owner) {
        return jdbc.queryForObject("""
                select count(*) from battlecard_request b join sku s on s.id = b.sku_id
                where b.deleted = false and b.status in ('NEW', 'IN_PROGRESS') and s.deleted = false
                  and exists (select 1 from sku_owner so where so.sku_id = s.id and so.user_id = ?)
                """, Long.class, owner);
    }

    /** Заявки на battle card, которые подал пользователь: сначала открытые. */
    public List<SkuRequest> battlecardsBy(long author, int limit) {
        return jdbc.query("""
                        select s.model, b.vendor, b.model vendor_model, b.status, '' full_name
                        from battlecard_request b join sku s on s.id = b.sku_id
                        where b.deleted = false and b.author_id = ? and s.deleted = false
                        order by case when b.status in ('NEW', 'IN_PROGRESS') then 0 else 1 end, b.updated_at desc, b.id desc
                        limit """ + " " + limit,
                (rs, i) -> new SkuRequest(rs.getString("model"), rs.getString("vendor"), rs.getString("vendor_model"),
                        rs.getString("status"), rs.getString("full_name")), author);
    }

    /** Открытые задачи пользователя на досках: сначала с ближайшим сроком. */
    public List<TaskRow> myTasks(long user, int limit) {
        return jdbc.query("select id, title, status, due_date from task where assignee_id = ? and status <> 'DONE' and archived = false"
                        + " order by case when due_date is null then 1 else 0 end, due_date, id limit " + limit,
                (rs, i) -> new TaskRow(rs.getLong("id"), rs.getString("title"), rs.getString("status"),
                        rs.getDate("due_date") == null ? null : rs.getDate("due_date").toLocalDate()), user);
    }

    public long[] myTaskCounts(long user, LocalDate today) {
        return jdbc.queryForObject("select count(*) n, coalesce(sum(case when due_date < ? then 1 else 0 end), 0) overdue from task"
                        + " where assignee_id = ? and status <> 'DONE' and archived = false",
                (rs, i) -> new long[] {rs.getLong("n"), rs.getLong("overdue")}, java.sql.Date.valueOf(today), user);
    }

    /** Вопросы и предложения правок, заданные пользователем: сначала открытые, потом свежие. */
    public List<QuestionRow> myQuestions(long author, int limit) {
        return jdbc.query("select id, question_text, status from question where author_id = ?"
                        + " order by case when status in ('NEW', 'IN_PROGRESS') then 0 else 1 end, updated_at desc, id desc limit " + limit,
                (rs, i) -> new QuestionRow(rs.getLong("id"), rs.getString("question_text"), rs.getString("status")), author);
    }

    /** Качество базы знаний по продактам: SKU, средняя заполненность, просроченные материалы, открытые вопросы. */
    public List<OwnerQuality> qualityByOwner(LocalDateTime now) {
        List<OwnerQuality> rows = jdbc.query("""
                        select u.id, u.full_name, count(*) n, avg(s.completeness) c
                        from sku_owner so join sku s on s.id = so.sku_id join app_user u on u.id = so.user_id
                        where s.deleted = false group by u.id, u.full_name order by u.full_name, u.id
                        """,
                (rs, i) -> new OwnerQuality(rs.getLong("id"), rs.getString("full_name"), rs.getLong("n"), rs.getDouble("c"), 0, 0));
        var stale = new java.util.HashMap<Long, Long>();
        jdbc.query("select owner_id, count(*) n from artifact where deleted = false and review_due_at < ? group by owner_id",
                rs -> {
                    stale.put(rs.getLong("owner_id"), rs.getLong("n"));
                }, Timestamp.valueOf(now));
        var questions = new java.util.HashMap<Long, Long>();
        jdbc.query("""
                select so.user_id, count(distinct q.id) n from question q join sku s on q.target_type = 'SKU' and s.id = q.target_id
                join sku_owner so on so.sku_id = s.id
                where q.kind = 'QUESTION' and q.status in ('NEW', 'IN_PROGRESS') and s.deleted = false group by so.user_id
                """, rs -> {
                    questions.put(rs.getLong("user_id"), rs.getLong("n"));
                });
        return rows.stream().map(r -> new OwnerQuality(r.userId(), r.name(), r.skus(), r.completeness(),
                stale.getOrDefault(r.userId(), 0L), questions.getOrDefault(r.userId(), 0L))).toList();
    }

    /** Материалы с просроченным ревью, которые открывали за последние дни (для подсказки продакту). */
    public long staleViewed(Long owner, LocalDateTime now, LocalDateTime since) {
        List<Object> args = new ArrayList<>(List.of(Timestamp.valueOf(now), Timestamp.valueOf(since)));
        if (owner != null) {
            args.add(owner);
        }
        return jdbc.queryForObject("""
                select count(*) from artifact a where a.deleted = false and a.review_due_at < ?
                  and exists (select 1 from view_log v where v.entity_type = 'ARTIFACT' and v.entity_id = a.id and v.at >= ?)
                """ + (owner == null ? "" : " and a.owner_id = ?"), Long.class, args.toArray());
    }

    /** Вопросы по SKU владельца, которые ждут ответа дольше заданного срока. */
    public long questionsWaiting(Long owner, LocalDateTime before) {
        List<Object> args = new ArrayList<>(List.of(Timestamp.valueOf(before)));
        if (owner != null) {
            args.add(owner);
        }
        return jdbc.queryForObject("""
                select count(*) from question q left join sku s on q.target_type = 'SKU' and s.id = q.target_id
                where q.kind = 'QUESTION' and q.status in ('NEW', 'IN_PROGRESS') and q.created_at < ?
                """ + (owner == null ? "" : " and exists (select 1 from sku_owner so where so.sku_id = s.id and so.user_id = ?)"),
                Long.class, args.toArray());
    }
}
