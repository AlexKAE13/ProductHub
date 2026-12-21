package ru.eltex.producthub.crm.repo;

import java.time.LocalDate;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Справочники причин проигрыша и конкурентов и отчет по ним. */
@Repository
public class LossRepository {

    public enum Kind {
        REASON("crm_loss_reason"), COMPETITOR("crm_competitor");

        private final String table;

        Kind(String table) {
            this.table = table;
        }
    }

    public record Item(long id, String name, boolean active) {
    }

    public record Row(String name, long deals) {
    }

    private final JdbcClient db;

    public LossRepository(JdbcClient db) {
        this.db = db;
    }

    public List<Item> items(String team, Kind kind, boolean onlyActive) {
        return db.sql("select id, name, active from " + kind.table + " where team_code = :team"
                        + (onlyActive ? " and active = true" : "") + " order by id")
                .param("team", team).query(Item.class).list();
    }

    public boolean usable(String team, Kind kind, long id) {
        return db.sql("select count(*) from " + kind.table + " where id = :id and team_code = :team and active = true")
                .param("id", id).param("team", team).query(Long.class).single() > 0;
    }

    public String name(Kind kind, long id) {
        return db.sql("select name from " + kind.table + " where id = :id").param("id", id).query(String.class).single();
    }

    public boolean exists(String team, Kind kind, String name) {
        return db.sql("select count(*) from " + kind.table + " where team_code = :team and lower(name) = :name")
                .param("team", team).param("name", name.toLowerCase(java.util.Locale.ROOT)).query(Long.class).single() > 0;
    }

    public void add(String team, Kind kind, String name) {
        db.sql("insert into " + kind.table + " (team_code, name) values (:team, :name)")
                .param("team", team).param("name", name).update();
    }

    public int setActive(String team, Kind kind, long id, boolean active) {
        return db.sql("update " + kind.table + " set active = :active where id = :id and team_code = :team")
                .param("active", active).param("id", id).param("team", team).update();
    }

    public long count(String team, Kind kind) {
        return db.sql("select count(*) from " + kind.table + " where team_code = :team")
                .param("team", team).query(Long.class).single();
    }

    public void addDefaults(String team, List<String> names) {
        for (String name : names) {
            add(team, Kind.REASON, name);
        }
    }

    /** Проигранные сделки по причинам или конкурентам за период (по дате закрытия). Менеджер видит свои сделки, руководитель - все. */
    public List<Row> report(String team, boolean lead, long viewer, Kind kind, LocalDate from, LocalDate through) {
        String column = kind == Kind.REASON ? "d.loss_reason_id" : "d.competitor_id";
        return db.sql("select coalesce(x.name, '') name, count(*) deals from crm_deal d"
                        + " join crm_company c on c.id = d.company_id"
                        + " left join " + kind.table + " x on x.id = " + column
                        + " where c.team_code = :team and c.deleted = false and d.deleted = false"
                        + " and d.state = 'CLOSED' and d.outcome = 'LOST'"
                        + " and (:lead = true or d.owner_id = :viewer or exists (select 1 from crm_deal_team tm"
                        + " where tm.deal_id = d.id and tm.user_id = :viewer))"
                        + " and (cast(:fromDate as date) is null or d.updated_at >= cast(:fromDate as date))"
                        + " and (cast(:throughDate as date) is null or d.updated_at < cast(:throughDate as date))"
                        + " group by x.name order by count(*) desc, x.name")
                .param("team", team).param("lead", lead).param("viewer", viewer)
                .param("fromDate", from).param("throughDate", through == null ? null : through.plusDays(1))
                .query(Row.class).list();
    }
}
