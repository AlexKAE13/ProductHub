package ru.eltex.producthub.dashboard.repo;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries.Money;

/**
 * Динамика сделок за период. Видимость та же, что в реестре сделок (см. DashboardCrmQueries).
 * Период задается датами, обе границы включительно.
 */
@Repository
public class DashboardTrendQueries {

    private static final String SOURCE = " from crm_deal d join crm_company c on c.id = d.company_id ";
    private static final String VISIBLE = """
             where c.team_code = :team and c.deleted = false and d.deleted = false
              and (:lead = true or d.owner_id = :viewer or exists (
                select 1 from crm_deal_team tm where tm.deal_id = d.id and tm.user_id = :viewer))
            """;
    private static final String EVENT = " join crm_deal_event e on e.deal_id = d.id ";
    private static final String CREATED = " and d.created_at >= :from and d.created_at < :until ";
    private static final String EVENT_IN = " and e.created_at >= :from and e.created_at < :until ";

    private final JdbcClient db;

    public DashboardTrendQueries(JdbcClient db) {
        this.db = db;
    }

    public record Move(long dealId, String dealName, String companyName, String fromStage, String toStage) {
    }

    private static Map<String, Object> args(Scope scope, LocalDate from, LocalDate to) {
        Map<String, Object> m = new HashMap<>(Map.of("team", scope.team(), "lead", scope.leading(), "viewer", scope.userId()));
        m.put("from", from.atStartOfDay());
        m.put("until", to.plusDays(1).atStartOfDay());
        return m;
    }

    public long newCount(Scope scope, LocalDate from, LocalDate to) {
        return db.sql("select count(*)" + SOURCE + VISIBLE + CREATED).params(args(scope, from, to)).query(Long.class).single();
    }

    public List<Money> newAmounts(Scope scope, LocalDate from, LocalDate to) {
        return db.sql("select d.currency, sum(d.amount) amount" + SOURCE + VISIBLE + CREATED
                        + " and d.amount is not null group by d.currency")
                .params(args(scope, from, to)).query(Money.class).list();
    }

    /** Сколько раз сделки меняли этап за период. */
    public long moveCount(Scope scope, LocalDate from, LocalDate to) {
        return db.sql("select count(*)" + SOURCE + EVENT + VISIBLE + " and e.kind = 'STAGE'" + EVENT_IN)
                .params(args(scope, from, to)).query(Long.class).single();
    }

    /** Сколько разных сделок продвинулось по этапам. */
    public long movedDeals(Scope scope, LocalDate from, LocalDate to) {
        return db.sql("select count(distinct d.id)" + SOURCE + EVENT + VISIBLE + " and e.kind = 'STAGE'" + EVENT_IN)
                .params(args(scope, from, to)).query(Long.class).single();
    }

    /** Последние смены этапов, сначала свежие. */
    public List<Move> moves(Scope scope, LocalDate from, LocalDate to, int limit) {
        return db.sql("select d.id deal_id, d.name deal_name, c.name company_name, e.old_value from_stage, e.new_value to_stage"
                        + SOURCE + EVENT + VISIBLE + " and e.kind = 'STAGE'" + EVENT_IN + " order by e.created_at desc, e.id desc limit "
                        + limit)
                .params(args(scope, from, to)).query(Move.class).list();
    }

    /** Закрытые сделки с исходом WON или LOST за период (по дате закрытия в журнале). */
    public long closedCount(Scope scope, String outcome, LocalDate from, LocalDate to) {
        return db.sql("select count(*)" + SOURCE + EVENT + VISIBLE + " and d.outcome = :outcome and e.kind = 'CLOSED'"
                        + " and e.new_value = :outcome" + EVENT_IN)
                .params(args(scope, from, to)).param("outcome", outcome).query(Long.class).single();
    }

    public List<Money> closedAmounts(Scope scope, String outcome, LocalDate from, LocalDate to) {
        return db.sql("select d.currency, sum(d.amount) amount" + SOURCE + EVENT + VISIBLE + " and d.outcome = :outcome"
                        + " and e.kind = 'CLOSED' and e.new_value = :outcome" + EVENT_IN + " and d.amount is not null group by d.currency")
                .params(args(scope, from, to)).param("outcome", outcome).query(Money.class).list();
    }
}
