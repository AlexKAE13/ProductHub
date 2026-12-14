package ru.eltex.producthub.dashboard.repo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.crm.domain.CrmData.Scope;

/**
 * Цифры CRM для дашборда. Видимость та же, что в реестре сделок: менеджер видит свои сделки и сделки, где он в команде,
 * руководитель и продакт - все сделки команды. Задачи менеджера - только назначенные ему (как в рабочем списке).
 */
@Repository
public class DashboardCrmQueries {

    private static final String SOURCE = " from crm_deal d join crm_company c on c.id = d.company_id ";
    private static final String VISIBLE = """
             where c.team_code = :team and c.deleted = false and d.deleted = false
              and (:lead = true or d.owner_id = :viewer or exists (
                select 1 from crm_deal_team tm where tm.deal_id = d.id and tm.user_id = :viewer))
            """;
    private static final String TASKS = " join crm_deal_task t on t.deal_id = d.id ";
    private static final String MY_TASK = " and t.archived = false and t.done_at is null and (:lead = true or t.assignee_id = :viewer) ";
    private static final String NO_NEXT = """
             not exists (select 1 from crm_deal_task tx where tx.deal_id = d.id and tx.done_at is null and tx.archived = false)
            """;
    /** Сделка без движения: не менялась, в журнале нет событий и задачи не закрывались с :quiet. */
    private static final String STALLED = """
             d.updated_at < :quiet
              and not exists (select 1 from crm_deal_event e where e.deal_id = d.id and e.created_at >= :quiet)
              and not exists (select 1 from crm_deal_task tq where tq.deal_id = d.id and tq.done_at >= :quiet)
            """;

    private final JdbcClient db;

    public DashboardCrmQueries(JdbcClient db) {
        this.db = db;
    }

    public record Money(String currency, BigDecimal amount) {
    }

    public record DealRow(long id, String name, String companyName, String flag, LocalDate dateValue) {
    }

    public record TaskRow(long id, long dealId, String title, String dealName, LocalDate dueOn, String dealFlag) {
    }

    public record StageRow(long pipelineId, String pipelineName, long stageId, String stageName, long n, String currency,
                           BigDecimal amount) {
    }

    public record OwnerRow(long ownerId, String ownerName, String currency, long open, BigDecimal amount, long noNext, long stalled) {
    }

    public record PersonCount(long userId, String name, long n) {
    }

    public record Biggest(long id, String name, String companyName, String currency, BigDecimal amount) {
    }

    public record Waiting(long dealId, String dealName, String edition, LocalDate sentOn) {
    }

    /** Самые крупные открытые сделки. */
    public List<Biggest> biggestOpen(Scope scope, int limit) {
        return db.sql("select d.id, d.name, c.name company_name, d.currency, d.amount" + SOURCE + VISIBLE
                        + " and d.state = 'ACTIVE' and d.amount is not null order by d.amount desc, d.id limit " + limit)
                .params(args(scope)).query(Biggest.class).list();
    }

    /** КП без подтверждения: сначала самые старые. */
    public List<Waiting> waitingProposals(Scope scope, int limit) {
        return db.sql("select d.id deal_id, d.name deal_name, pr.edition, pr.sent_on" + SOURCE
                        + " join crm_deal_proposal pr on pr.deal_id = d.id " + VISIBLE
                        + " and d.state <> 'CLOSED' and pr.confirmed_on is null order by pr.sent_on, pr.id limit " + limit)
                .params(args(scope)).query(Waiting.class).list();
    }

    public record Proposals(long sent, long confirmed, long waiting, long waitingLong) {
    }

    private static Map<String, Object> args(Scope scope) {
        return new HashMap<>(Map.of("team", scope.team(), "lead", scope.leading(), "viewer", scope.userId()));
    }

    /** Открытые (активные) сделки с суммой: суммы по валютам. */
    public List<Money> openAmounts(Scope scope) {
        return db.sql("select d.currency, sum(d.amount) amount" + SOURCE + VISIBLE
                        + " and d.state = 'ACTIVE' and d.amount is not null group by d.currency order by d.currency")
                .params(args(scope)).query(Money.class).list();
    }

    public long openCount(Scope scope) {
        return db.sql("select count(*)" + SOURCE + VISIBLE + " and d.state = 'ACTIVE'").params(args(scope)).query(Long.class).single();
    }

    public List<TaskRow> overdueTasks(Scope scope, LocalDate today, int limit) {
        return db.sql("select t.id, t.deal_id, t.title, d.name deal_name, t.due_on, d.flag deal_flag" + SOURCE + TASKS + VISIBLE
                        + " and d.state = 'ACTIVE'" + MY_TASK + " and t.due_on < :today"
                        + " order by case d.flag when 'RED' then 0 when 'YELLOW' then 1 else 2 end, t.due_on, t.id limit " + limit)
                .params(args(scope)).param("today", today).query(TaskRow.class).list();
    }

    /** Число просроченных задач и сколько из них по сделкам с красным флагом. */
    public long[] overdueCount(Scope scope, LocalDate today) {
        return db.sql("select count(*) n, coalesce(sum(case when d.flag = 'RED' then 1 else 0 end), 0) red" + SOURCE + TASKS + VISIBLE
                        + " and d.state = 'ACTIVE'" + MY_TASK + " and t.due_on < :today")
                .params(args(scope)).param("today", today).query((rs, i) -> new long[] {rs.getLong("n"), rs.getLong("red")}).single();
    }

    public List<TaskRow> tasksBetween(Scope scope, LocalDate from, LocalDate through, int limit) {
        return db.sql("select t.id, t.deal_id, t.title, d.name deal_name, t.due_on, d.flag deal_flag" + SOURCE + TASKS + VISIBLE
                        + " and d.state = 'ACTIVE'" + MY_TASK + " and t.due_on between :from and :through order by t.due_on, t.id limit " + limit)
                .params(args(scope)).param("from", from).param("through", through).query(TaskRow.class).list();
    }

    public long noNextCount(Scope scope) {
        return db.sql("select count(*)" + SOURCE + VISIBLE + " and d.state = 'ACTIVE' and" + NO_NEXT)
                .params(args(scope)).query(Long.class).single();
    }

    public List<DealRow> noNext(Scope scope, int limit) {
        return db.sql("select d.id, d.name, c.name company_name, d.flag, cast(d.updated_at as date) date_value" + SOURCE + VISIBLE
                        + " and d.state = 'ACTIVE' and" + NO_NEXT + " order by d.updated_at, d.id limit " + limit)
                .params(args(scope)).query(DealRow.class).list();
    }

    public long stalledCount(Scope scope, LocalDateTime quiet) {
        return db.sql("select count(*)" + SOURCE + VISIBLE + " and d.state = 'ACTIVE' and" + STALLED)
                .params(args(scope)).param("quiet", quiet).query(Long.class).single();
    }

    public List<DealRow> stalled(Scope scope, LocalDateTime quiet, int limit) {
        return db.sql("select d.id, d.name, c.name company_name, d.flag, cast(d.updated_at as date) date_value" + SOURCE + VISIBLE
                        + " and d.state = 'ACTIVE' and" + STALLED + " order by d.updated_at, d.id limit " + limit)
                .params(args(scope)).param("quiet", quiet).query(DealRow.class).list();
    }

    /** Сделки с флагом: сначала красные. */
    public List<DealRow> flagged(Scope scope, int limit) {
        return db.sql("select d.id, d.name, c.name company_name, d.flag, cast(d.updated_at as date) date_value" + SOURCE + VISIBLE
                        + " and d.state = 'ACTIVE' and d.flag <> 'NONE'"
                        + " order by case d.flag when 'RED' then 0 else 1 end, d.updated_at desc, d.id limit " + limit)
                .params(args(scope)).query(DealRow.class).list();
    }

    public List<DealRow> resumeBy(Scope scope, LocalDate through, int limit) {
        return db.sql("select d.id, d.name, c.name company_name, d.flag, d.resume_on date_value" + SOURCE + VISIBLE
                        + " and d.state = 'PAUSED' and d.resume_on <= :through order by d.resume_on, d.id limit " + limit)
                .params(args(scope)).param("through", through).query(DealRow.class).list();
    }

    public List<DealRow> registrationBetween(Scope scope, LocalDate from, LocalDate through, int limit) {
        return db.sql("select d.id, d.name, c.name company_name, d.flag, d.registration_until date_value" + SOURCE + VISIBLE
                        + " and d.state <> 'CLOSED' and d.registration_until between :from and :through"
                        + " order by d.registration_until, d.id limit " + limit)
                .params(args(scope)).param("from", from).param("through", through).query(DealRow.class).list();
    }

    /** Активные сделки по этапам опубликованных воронок, в порядке этапов. */
    public List<StageRow> funnel(Scope scope) {
        return db.sql("""
                        select p.id pipeline_id, p.name pipeline_name, st.id stage_id, st.name stage_name, st.sort_order,
                               count(d.id) n, d.currency, sum(d.amount) amount
                        from crm_pipeline p join crm_stage st on st.pipeline_id = p.id
                        left join (select d.id, d.stage_id, d.currency, d.amount""" + SOURCE + VISIBLE + """
                         and d.state = 'ACTIVE') d on d.stage_id = st.id
                        where p.team_code = :team and p.is_published = true and st.is_active = true
                        group by p.id, p.name, st.id, st.name, st.sort_order, d.currency
                        order by p.id, st.sort_order, st.id
                        """)
                .params(args(scope)).query((rs, i) -> new StageRow(rs.getLong("pipeline_id"), rs.getString("pipeline_name"),
                        rs.getLong("stage_id"), rs.getString("stage_name"), rs.getLong("n"), rs.getString("currency"),
                        rs.getBigDecimal("amount")))
                .list();
    }

    public Proposals proposals(Scope scope, LocalDate longAgo) {
        return db.sql("""
                        select count(*) sent,
                               coalesce(sum(case when pr.confirmed_on is not null then 1 else 0 end), 0) confirmed,
                               coalesce(sum(case when pr.confirmed_on is null then 1 else 0 end), 0) waiting,
                               coalesce(sum(case when pr.confirmed_on is null and pr.sent_on < :longAgo then 1 else 0 end), 0) waiting_long
                        """ + SOURCE + " join crm_deal_proposal pr on pr.deal_id = d.id " + VISIBLE + " and d.state <> 'CLOSED'")
                .params(args(scope)).param("longAgo", longAgo)
                .query((rs, i) -> new Proposals(rs.getLong("sent"), rs.getLong("confirmed"), rs.getLong("waiting"),
                        rs.getLong("waiting_long")))
                .single();
    }

    /** Сводка по ответственным: открытые сделки, суммы по валютам, без шага, зависшие. */
    public List<OwnerRow> byOwner(Scope scope, LocalDateTime quiet) {
        return db.sql("select d.owner_id, u.full_name, d.currency, count(*) n, sum(d.amount) amount,"
                        + " sum(case when" + NO_NEXT + " then 1 else 0 end) no_next,"
                        + " sum(case when" + STALLED + " then 1 else 0 end) stalled"
                        + SOURCE + " join app_user u on u.id = d.owner_id " + VISIBLE + " and d.state = 'ACTIVE'"
                        + " group by d.owner_id, u.full_name, d.currency order by u.full_name, d.owner_id, d.currency")
                .params(args(scope)).param("quiet", quiet)
                .query((rs, i) -> new OwnerRow(rs.getLong("owner_id"), rs.getString("full_name"), rs.getString("currency"),
                        rs.getLong("n"), rs.getBigDecimal("amount"), rs.getLong("no_next"), rs.getLong("stalled")))
                .list();
    }

    /** Просроченные задачи по сделкам: по исполнителям, больше всего сверху. */
    public List<PersonCount> overdueByAssignee(Scope scope, LocalDate today) {
        return db.sql("select t.assignee_id, a.full_name, count(*) n" + SOURCE + TASKS + " join app_user a on a.id = t.assignee_id "
                        + VISIBLE + " and d.state = 'ACTIVE'" + MY_TASK + " and t.due_on < :today"
                        + " group by t.assignee_id, a.full_name order by n desc, a.full_name")
                .params(args(scope)).param("today", today)
                .query((rs, i) -> new PersonCount(rs.getLong("assignee_id"), rs.getString("full_name"), rs.getLong("n"))).list();
    }

    /** Этап, на котором больше всего зависших сделок (для подсказки руководителю). */
    public List<StageRow> stalledByStage(Scope scope, LocalDateTime quiet) {
        return db.sql("select d.pipeline_id, p.name pipeline_name, d.stage_id, st.name stage_name, count(*) n" + SOURCE
                        + " join crm_stage st on st.id = d.stage_id join crm_pipeline p on p.id = d.pipeline_id "
                        + VISIBLE + " and d.state = 'ACTIVE' and" + STALLED
                        + " group by d.pipeline_id, p.name, d.stage_id, st.name order by n desc, d.stage_id limit 1")
                .params(args(scope)).param("quiet", quiet)
                .query((rs, i) -> new StageRow(rs.getLong("pipeline_id"), rs.getString("pipeline_name"), rs.getLong("stage_id"),
                        rs.getString("stage_name"), rs.getLong("n"), "", null))
                .list();
    }
}
