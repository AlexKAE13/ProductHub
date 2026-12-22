package ru.eltex.producthub.crm.repo;

import static ru.eltex.producthub.crm.domain.DealForms.clean;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.DealData.Column;
import ru.eltex.producthub.crm.domain.DealData.ContactOption;
import ru.eltex.producthub.crm.domain.DealData.Counters;
import ru.eltex.producthub.crm.domain.DealData.Deal;
import ru.eltex.producthub.crm.domain.DealData.Event;
import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.domain.DealData.Feed;
import ru.eltex.producthub.crm.domain.DealData.LineDeal;
import ru.eltex.producthub.crm.domain.DealData.LineShare;
import ru.eltex.producthub.crm.domain.DealData.Member;
import ru.eltex.producthub.crm.domain.DealData.Option;
import ru.eltex.producthub.crm.domain.DealData.Party;
import ru.eltex.producthub.crm.domain.DealData.Priority;
import ru.eltex.producthub.crm.domain.DealData.Proposal;
import ru.eltex.producthub.crm.domain.DealData.SiteOption;
import ru.eltex.producthub.crm.domain.DealData.SkuDeal;
import ru.eltex.producthub.crm.domain.DealData.Stage;
import ru.eltex.producthub.crm.domain.DealData.Task;
import ru.eltex.producthub.crm.domain.DealData.Total;
import ru.eltex.producthub.crm.domain.DealData.Work;
import ru.eltex.producthub.crm.domain.DealForms.DealForm;
import ru.eltex.producthub.crm.domain.DealForms.Filter;
import ru.eltex.producthub.crm.domain.DealForms.PartyForm;
import ru.eltex.producthub.crm.domain.DealForms.ProposalForm;
import ru.eltex.producthub.sku.service.ModelNormalizer;

@Repository
public class DealRepository {

    private static final String COLUMNS = """
            d.*, c.name company_name, s.name site_name, u.full_name owner_name, st.name stage_name,
            nt.title next_title, nt.due_on next_due, nt.due_mode next_due_mode,
            lr.name loss_reason_name, cp.name competitor_name,
            pc.name partner_company_name, pk.name partner_contact_name, pt.name price_type_name
            """;
    private static final String SOURCE = " from crm_deal d join crm_company c on c.id = d.company_id ";
    private static final String DISPLAY = SOURCE + """
            join app_user u on u.id = d.owner_id join crm_stage st on st.id = d.stage_id
            left join crm_loss_reason lr on lr.id = d.loss_reason_id left join crm_competitor cp on cp.id = d.competitor_id
            left join crm_company pc on pc.id = d.partner_company_id left join crm_contact pk on pk.id = d.partner_contact_id
            left join crm_deal_dictionary pt on pt.id = d.price_type_id
            left join crm_site s on s.id = d.site_id left join crm_deal_task nt on nt.id = (
                select tx.id from crm_deal_task tx where tx.deal_id = d.id and tx.done_at is null and tx.archived = false
                order by tx.due_on, tx.id limit 1)
            """;
    private static final String VISIBLE = """
            where c.team_code = :team and c.deleted = false and d.deleted = false
              and (:lead = true or d.owner_id = :viewer or exists (
                select 1 from crm_deal_team tm where tm.deal_id = d.id and tm.user_id = :viewer))
            """;
    private static final String TASK_COLUMNS = """
            t.id, t.deal_id, t.title, t.description, t.assignee_id, a.full_name assignee_name,
            t.due_on, t.done_at, d.name deal_name, t.status, d.flag deal_flag, t.due_mode
            """;

    private final JdbcClient db;
    private final JdbcTemplate sql;

    public DealRepository(JdbcClient db, JdbcTemplate sql) {
        this.db = db;
        this.sql = sql;
    }

    public boolean scopePreference(long userId) {
        return db.sql("select mine from crm_deal_scope_pref where user_id = :user").param("user", userId)
                .query(Boolean.class).optional().orElse(false);
    }

    public void saveScopePreference(long userId, boolean mine) {
        int changed = db.sql("update crm_deal_scope_pref set mine = :mine where user_id = :user")
                .param("mine", mine).param("user", userId).update();
        if (changed == 0) {
            db.sql("insert into crm_deal_scope_pref (user_id, mine) values (:user, :mine)")
                    .param("user", userId).param("mine", mine).update();
        }
    }

    private record Search(String where, Map<String, Object> args, String order) {
    }

    private static Map<String, Object> visibility(Scope scope) {
        return new HashMap<>(Map.of("team", scope.team(), "lead", scope.leading(), "viewer", scope.userId()));
    }

    private Search search(Scope scope, Filter f, LocalDate today, Long pipeline, List<Long> found) {
        Scope selected = scope.leading() && Boolean.TRUE.equals(f.mine()) ? new Scope(scope.userId(), scope.team(), false) : scope;
        Map<String, Object> args = visibility(selected);
        var where = new StringBuilder(VISIBLE);
        String q = clean(f.q());
        if (!q.isEmpty()) {
            Optional<Long> numberMatch = exactNumber(selected, q);
            if (numberMatch.isPresent()) {
                where.append(" and d.id = :number");
                args.put("number", numberMatch.get());
            } else {
                where.append(" and (lower(d.name) like :text escape '!'").append(found.isEmpty() ? ")" : " or d.id in (:found))");
                args.put("text", like(q));
                if (!found.isEmpty()) {
                    args.put("found", found);
                }
            }
        }
        eq(where, args, "pipeline_id", pipeline);
        eq(where, args, "stage_id", f.stage());
        eq(where, args, "company_id", f.company());
        eq(where, args, "site_id", f.site());
        eq(where, args, "owner_id", f.owner());
        eq(where, args, "state", f.state() == null ? null : f.state().name());
        eq(where, args, "priority", f.priority() == null ? null : f.priority().name());
        eq(where, args, "price_type_id", f.priceType());
        if (f.marketing() != null) {
            where.append(" and exists (select 1 from crm_deal_marketing dm where dm.deal_id = d.id and dm.event_id = :marketing)");
            args.put("marketing", f.marketing());
        }
        if (!clean(f.article()).isEmpty()) {
            where.append(" and exists (select 1 from crm_deal_item di left join sku ds on ds.id = di.sku_id where di.deal_id = d.id"
                    + " and (di.article_normalized like :article escape '!' or ds.model_normalized like :article escape '!'))");
            args.put("article", like(ModelNormalizer.normalize(f.article())).toUpperCase(Locale.ROOT));
        }
        if (!clean(f.direction()).isEmpty()) {
            where.append(" and lower(d.direction) = :direction");
            args.put("direction", clean(f.direction()).toLowerCase(Locale.ROOT));
        }
        if (!clean(f.partner()).isEmpty()) {
            where.append("""
                     and (exists (select 1 from crm_deal_party p where p.deal_id = d.id and p.party_kind = 'PARTNER'
                     and lower(p.name) like :partner escape '!') or exists (select 1 from crm_company pf
                     where pf.id = d.partner_company_id and lower(pf.name) like :partner escape '!'))
                    """);
            args.put("partner", like(f.partner()));
        }
        if (f.from() != null) {
            where.append(" and d.created_at >= :fromDate");
            args.put("fromDate", f.from().atStartOfDay());
        }
        if (f.through() != null) {
            where.append(" and d.created_at < :throughDate");
            args.put("throughDate", f.through().plusDays(1).atStartOfDay());
        }
        if (Boolean.TRUE.equals(f.registrationExpired())) {
            where.append(" and d.registration_until < :today");
            args.put("today", today);
        }
        if (f.registrationThrough() != null) {
            where.append(" and d.registration_until between :today and :registrationThrough");
            args.put("today", today);
            args.put("registrationThrough", f.registrationThrough());
        }
        if (Boolean.TRUE.equals(f.noNext())) {
            where.append(" and d.state = 'ACTIVE' and not exists (select 1 from crm_deal_task tx where tx.deal_id = d.id and tx.done_at is null and tx.archived = false)");
        }
        if (Boolean.TRUE.equals(f.resumeDue())) {
            where.append(" and d.state = 'PAUSED' and d.resume_on <= :today");
            args.put("today", today);
        }
        String order = f.sort() == null ? "d.updated_at desc, d.id desc" : switch (f.sort()) {
            case UPDATED -> "d.updated_at desc, d.id desc";
            case CREATED -> "d.created_at desc, d.id desc";
            case AMOUNT -> "d.currency, d.amount desc nulls last, d.id desc";
        };
        return new Search(where.toString(), args, "case d.flag when 'RED' then 0 when 'YELLOW' then 1 else 2 end, " + order);
    }

    private Optional<Long> exactNumber(Scope scope, String q) {
        long current = number(q);
        if (q.matches("(?i)CRM-[0-9]+")) {
            return Optional.of(current);
        }
        Optional<Long> legacy = db.sql("select d.id " + SOURCE + VISIBLE
                        + " and d.legacy_number in (:original, :normalized) order by d.id limit 1")
                .params(visibility(scope)).param("original", q).param("normalized", q.toUpperCase(Locale.ROOT))
                .query(Long.class).optional();
        return legacy.isEmpty() && current > 0 ? Optional.of(current) : legacy;
    }

    private static void eq(StringBuilder where, Map<String, Object> args, String column, Object value) {
        if (value != null) {
            where.append(" and d.").append(column).append(" = :").append(column);
            args.put(column, value);
        }
    }

    private static String like(String text) {
        return "%" + text.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static long number(String q) {
        try {
            return Long.parseLong(q.toUpperCase(Locale.ROOT).replaceFirst("^CRM-", ""));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    public record MapDeal(long id, String name, Long siteId, String stage, String owner, String next, LocalDate due) {
    }

    public List<MapDeal> companyMapDeals(Scope scope, long company) {
        return companyDeals(scope, company, false);
    }

    public List<MapDeal> activeCompanyDeals(Scope scope, long company) {
        return companyDeals(scope, company, true);
    }

    private List<MapDeal> companyDeals(Scope scope, long company, boolean activeOnly) {
        return db.sql("""
                        select d.id, d.name, d.site_id, st.name stage, u.full_name owner_name, nt.title next_title, nt.due_on
                        """ + DISPLAY + VISIBLE + " and d.company_id = :company"
                        + (activeOnly ? " and d.state = 'ACTIVE'" : "")
                        + " order by d.updated_at desc, d.id desc" + (activeOnly ? " limit 5" : ""))
                .params(visibility(scope)).param("company", company)
                .query((rs, row) -> new MapDeal(rs.getLong("id"), rs.getString("name"), rs.getObject("site_id", Long.class),
                        rs.getString("stage"), rs.getString("owner_name"), rs.getString("next_title"),
                        rs.getObject("due_on", LocalDate.class))).list();
    }

    public Optional<Deal> find(Scope scope, long id) {
        return db.sql("select " + COLUMNS + DISPLAY + VISIBLE + " and d.id = :id").params(visibility(scope)).param("id", id)
                .query(Deal.class).optional();
    }

    public Page<Deal> list(Scope scope, Filter filter, LocalDate today, PageRequest page, List<Long> found) {
        Search s = search(scope, filter, today, filter.pipeline(), found);
        long total = db.sql("select count(*) " + SOURCE + s.where()).params(s.args()).query(Long.class).single();
        if (page.getOffset() >= total) {
            return new PageImpl<>(List.of(), page, total);
        }
        List<Deal> rows = db.sql("select " + COLUMNS + DISPLAY + s.where() + " order by " + s.order() + " limit :size offset :offset")
                .params(s.args()).param("size", page.getPageSize()).param("offset", page.getOffset())
                .query(Deal.class).list();
        return new PageImpl<>(rows, page, total);
    }

    public List<Column> board(Scope scope, Filter filter, LocalDate today, long pipeline,
                              List<Stage> stages, int perStage, List<Long> found) {
        Search s = search(scope, filter, today, pipeline, found);
        List<Deal> rows = db.sql("select * from (select " + COLUMNS
                        + ", row_number() over (partition by d.stage_id order by " + s.order() + ") as row_index "
                        + DISPLAY + s.where() + ") ranked where row_index <= :size order by row_index")
                .params(s.args()).param("size", perStage).query(Deal.class).list();
        List<Total> totals = db.sql("select d.stage_id, d.currency, count(*) deal_count, sum(d.amount) amount "
                        + SOURCE + s.where() + " group by d.stage_id, d.currency order by d.currency")
                .params(s.args()).query(Total.class).list();
        return stages.stream().map(stage -> {
            List<Total> stageTotals = totals.stream().filter(t -> t.stageId() == stage.id()).toList();
            return new Column(stage, rows.stream().filter(d -> d.stageId() == stage.id()).toList(), stageTotals,
                    stageTotals.stream().mapToLong(Total::dealCount).sum());
        }).filter(column -> column.stage().active() || column.count() > 0).toList();
    }

    public List<Option> companies(Scope scope) {
        return db.sql("""
                        select c.id, c.name from crm_company c where c.team_code = :team and c.deleted = false
                          and (:lead = true or exists (select 1 from crm_assignment a where a.company_id = c.id and a.user_id = :viewer))
                        order by c.name, c.id
                        """).params(visibility(scope)).query(Option.class).list();
    }

    public List<Option> locations(Scope scope) {
        return siteOptions(scope).stream().map(s -> new Option(s.id(), s.name())).toList();
    }

    public List<SiteOption> siteOptions(Scope scope) {
        return db.sql("""
                        select s.id, c.id company_id, concat(c.name, ' / ', s.name) name
                        from crm_site s join crm_company c on c.id = s.company_id
                        where c.team_code = :team and c.deleted = false
                          and (:lead = true or exists (select 1 from crm_assignment a where a.company_id = c.id and a.user_id = :viewer))
                        order by c.name, s.name, s.id
                        """).params(visibility(scope)).query(SiteOption.class).list();
    }

    public List<Member> members(long deal) {
        return db.sql("""
                        select u.id, u.full_name name, t.role_id, r.name role_name, t.assigned_at
                        from crm_deal_team t join app_user u on u.id = t.user_id
                        left join crm_deal_dictionary r on r.id = t.role_id
                        where t.deal_id = :deal order by u.full_name, u.id
                        """).param("deal", deal).query(Member.class).list();
    }

    /** Счетчики по активным и отложенным сделкам одним запросом; закрытый архив не читается. */
    public Counters counters(Scope scope, boolean mine, LocalDate today) {
        Scope selected = scope.leading() && mine ? new Scope(scope.userId(), scope.team(), false) : scope;
        return db.sql("""
                        select coalesce(sum(case when d.state = 'ACTIVE' and not exists (select 1 from crm_deal_task tx
                                 where tx.deal_id = d.id and tx.done_at is null and tx.archived = false) then 1 else 0 end), 0) no_next,
                               coalesce(sum(case when d.state = 'PAUSED' and d.resume_on <= :today then 1 else 0 end), 0) resume_due,
                               coalesce(sum(case when d.state = 'ACTIVE' and d.registration_until < :today then 1 else 0 end), 0) registration_expired,
                               coalesce(sum(case when d.state = 'ACTIVE' and d.priority = 'HIGH' then 1 else 0 end), 0) high
                        """ + SOURCE + VISIBLE + " and d.state in ('ACTIVE', 'PAUSED')")
                .params(visibility(selected)).param("today", today).query(Counters.class).single();
    }

    /** Какие из этих сделок пользователь вправе видеть. */
    public java.util.Set<Long> visibleIds(Scope scope, java.util.Collection<Long> ids) {
        if (ids.isEmpty()) {
            return java.util.Set.of();
        }
        return new java.util.HashSet<>(db.sql("select d.id " + SOURCE + VISIBLE + " and d.id in (:ids)")
                .params(visibility(scope)).param("ids", ids).query(Long.class).list());
    }

    /** Сделки с этим артикулом в спецификации, видимые пользователю: одна строка на сделку. */
    public List<SkuDeal> skuDeals(Scope scope, long sku, String normalized) {
        return db.sql("""
                        select d.id deal_id, d.name deal_name, c.name company, st.name stage, d.state, i.quantity
                        from (select deal_id, sum(quantity) quantity from crm_deal_item
                              where sku_id = :sku or (sku_id is null and article_normalized = :article) group by deal_id) i
                        join crm_deal d on d.id = i.deal_id join crm_company c on c.id = d.company_id
                        join crm_stage st on st.id = d.stage_id
                        """ + VISIBLE + " order by case d.state when 'ACTIVE' then 0 when 'PAUSED' then 1 else 2 end, d.updated_at desc, d.id desc")
                .params(visibility(scope)).param("sku", sku).param("article", normalized).query(SkuDeal.class).list();
    }

    public List<Party> parties(long deal) {
        return db.sql("""
                        select p.id, p.name, p.party_kind, p.party_role, p.sort_order, p.contact_id, k.position contact_position,
                               c.id contact_company_id, c.name contact_company
                        from crm_deal_party p left join crm_contact k on k.id = p.contact_id
                        left join crm_company c on c.id = k.company_id
                        where p.deal_id = :deal order by p.sort_order, p.id
                        """)
                .param("deal", deal).query(Party.class).list();
    }

    public List<Proposal> proposals(long deal) {
        return db.sql("select * from crm_deal_proposal where deal_id = :deal order by sent_on desc, id desc")
                .param("deal", deal).query(Proposal.class).list();
    }

    public List<Task> tasks(long deal) {
        return db.sql("select " + TASK_COLUMNS + """
                        from crm_deal_task t join crm_deal d on d.id = t.deal_id join app_user a on a.id = t.assignee_id
                        where t.deal_id = :deal and t.archived = false order by t.done_at nulls first, t.due_on, t.id
                        """).param("deal", deal).query(Task.class).list();
    }

    public List<Task> work(Scope scope, Work mode, LocalDate today) {
        String date = switch (mode) {
            case ALL -> null;
            case TODAY -> " = ";
            case UPCOMING -> " > ";
            case OVERDUE -> " < ";
        };
        return db.sql("select " + TASK_COLUMNS + SOURCE
                        + " join crm_deal_task t on t.deal_id = d.id join app_user a on a.id = t.assignee_id "
                        + VISIBLE
                        + " and d.state = 'ACTIVE' and t.archived = false and (:lead = true or t.assignee_id = :viewer)"
                        + (date == null ? "" : " and t.done_at is null and t.due_on" + date + ":today") + " order by t.due_on, t.id")
                .params(visibility(scope)).params(date == null ? Map.of() : Map.of("today", today)).query(Task.class).list();
    }

    public List<Task> archivedTasks(Scope scope) {
        return db.sql("select " + TASK_COLUMNS + SOURCE
                + " join crm_deal_task t on t.deal_id = d.id join app_user a on a.id = t.assignee_id "
                + VISIBLE + " and t.archived = true and (:lead = true or t.assignee_id = :viewer)"
                + " order by t.done_at desc nulls last, t.id desc")
                .params(visibility(scope)).query(Task.class).list();
    }

    public List<Event> events(long deal, EventKind kind, Feed feed) {
        String part = kind != null ? "" : switch (feed) {
            case ALL -> "";
            case COMMENTS -> " and kind = 'COMMENT'";
            case CHANGES -> " and kind <> 'COMMENT'";
        };
        return db.sql("select * from crm_deal_event where deal_id = :deal and (:allKinds = true or kind = :kind)" + part
                        + " order by created_at desc, id desc limit 100").param("deal", deal).param("allKinds", kind == null).param("kind", kind == null ? "" : kind.name())
                .query(Event.class).list();
    }

    public void lock(long id) {
        db.sql("select id from crm_deal where id = :id for update").param("id", id).query(Long.class).single();
    }

    public long add(DealForm f, long stage) {
        return insert("""
                insert into crm_deal (company_id, site_id, pipeline_id, stage_id, owner_id, name, direction,
                description, product_class, specification_url, expected_date_source, registration_ref,
                registration_status, registration_until, amount, currency, deal_type, manager_category, expected_payment_on)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, f.companyId(), f.siteId(), f.pipelineId(), stage, f.ownerId(), clean(f.name()), clean(f.direction()),
                clean(f.description()), clean(f.productClass()), clean(f.specificationUrl()), clean(f.expectedDateSource()),
                clean(f.registrationRef()), clean(f.registrationStatus()), f.registrationUntil(), f.amount(),
                clean(f.currency()).toUpperCase(Locale.ROOT), f.type().name(), f.category().name(), f.expectedPaymentOn());
    }

    public void edit(long id, DealForm f) {
        sql.update("""
                update crm_deal set company_id = ?, site_id = ?, owner_id = ?, name = ?, direction = ?, description = ?,
                product_class = ?, specification_url = ?, expected_date_source = ?, registration_ref = ?, registration_status = ?,
                registration_until = ?, amount = ?, currency = ?, deal_type = ?, manager_category = ?, expected_payment_on = ?,
                version = version + 1, updated_at = current_timestamp where id = ?
                """, f.companyId(), f.siteId(), f.ownerId(), clean(f.name()), clean(f.direction()), clean(f.description()),
                clean(f.productClass()), clean(f.specificationUrl()), clean(f.expectedDateSource()), clean(f.registrationRef()),
                clean(f.registrationStatus()), f.registrationUntil(), f.amount(), clean(f.currency()).toUpperCase(Locale.ROOT),
                f.type().name(), f.category().name(), f.expectedPaymentOn(), id);
    }

    public List<LineShare> lines(long deal) {
        return db.sql("""
                select l.id line_id, l.code, l.name, dl.share_percent share from crm_deal_line dl
                join product_line l on l.id = dl.line_id where dl.deal_id = :deal order by l.sort_order, l.id
                """).param("deal", deal).query(LineShare.class).list();
    }

    public List<Option> lineOptions() {
        return db.sql("select id, name || ' (' || code || ')' name from product_line order by sort_order, id")
                .query(Option.class).list();
    }

    public long knownLines(java.util.Collection<Long> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        return db.sql("select count(*) from product_line where id in (:ids)").param("ids", ids).query(Long.class).single();
    }

    public void replaceLines(long deal, Map<Long, java.math.BigDecimal> shares) {
        sql.update("delete from crm_deal_line where deal_id = ?", deal);
        shares.forEach((line, share) -> sql.update(
                "insert into crm_deal_line (deal_id, line_id, share_percent) values (?, ?, ?)", deal, line, share));
    }

    public Optional<Option> line(long id) {
        return db.sql("select id, name || ' (' || code || ')' name from product_line where id = :id").param("id", id)
                .query(Option.class).optional();
    }

    /** Сделки линейки в пределах видимости пользователя: одним запросом, без N+1. */
    public List<LineDeal> lineDeals(Scope scope, long line) {
        return db.sql("""
                select d.id deal_id, d.name deal_name, c.name company, u.full_name owner, st.name stage, d.state,
                       dl.share_percent share, d.amount, d.currency,
                       case when d.amount is null then null else round(d.amount * dl.share_percent / 100, 2) end line_amount
                from crm_deal_line dl join crm_deal d on d.id = dl.deal_id join crm_company c on c.id = d.company_id
                join app_user u on u.id = d.owner_id join crm_stage st on st.id = d.stage_id
                """ + VISIBLE + " and dl.line_id = :line order by d.updated_at desc, d.id desc").params(visibility(scope))
                .param("line", line).query(LineDeal.class).list();
    }

    public void stage(long id, long target) {
        sql.update("update crm_deal set stage_id = ?, version = version + 1, updated_at = current_timestamp where id = ?", target, id);
    }

    public void state(long id, String state, String outcome, String reason, LocalDate resume) {
        state(id, state, outcome, reason, resume, null, null);
    }

    public void state(long id, String state, String outcome, String reason, LocalDate resume, Long lossReason, Long competitor) {
        sql.update("""
                update crm_deal set state = ?, outcome = ?, reason = ?, resume_on = ?, loss_reason_id = ?, competitor_id = ?,
                version = version + 1, updated_at = current_timestamp where id = ?
                """, state, outcome, reason, resume, lossReason, competitor, id);
    }

    public void addTeam(long id, long user, Long role) {
        sql.update("insert into crm_deal_team (deal_id, user_id, role_id, assigned_at) values (?, ?, ?, current_timestamp)", id, user, role);
    }

    public void teamRole(long id, long user, Long role) {
        sql.update("update crm_deal_team set role_id = ?, assigned_at = current_timestamp where deal_id = ? and user_id = ?", role, id, user);
    }

    public void removeTeam(long id, long user) {
        sql.update("delete from crm_deal_team where deal_id = ? and user_id = ?", id, user);
    }

    public void removeParty(long id, long party) {
        sql.update("delete from crm_deal_party where deal_id = ? and id = ?", id, party);
    }

    public void terms(long id, Priority priority, Long partner, Long contact, Long priceType) {
        sql.update("""
                update crm_deal set priority = ?, partner_company_id = ?, partner_contact_id = ?, price_type_id = ?,
                version = version + 1, updated_at = current_timestamp where id = ?
                """, priority.name(), partner, contact, priceType, id);
    }

    public List<ContactOption> contacts(java.util.Collection<Long> companies) {
        if (companies.isEmpty()) {
            return List.of();
        }
        return db.sql("""
                select k.id, k.company_id, c.name company, k.name, k.position from crm_contact k
                join crm_company c on c.id = k.company_id where k.company_id in (:ids) order by c.name, k.name, k.id
                """).param("ids", companies).query(ContactOption.class).list();
    }

    public void addParty(long id, String name, PartyForm f) {
        sql.update("insert into crm_deal_party (deal_id, name, party_kind, party_role, sort_order, contact_id) values (?, ?, ?, ?, ?, ?)",
                id, name, f.kind().name(), clean(f.role()), f.position(), f.contactId());
    }

    public void addProposal(long id, ProposalForm f) {
        sql.update("insert into crm_deal_proposal (deal_id, edition, recipient, sent_on, document_url) values (?, ?, ?, ?, ?)",
                id, clean(f.edition()), clean(f.recipient()), f.sentOn(), clean(f.url()));
    }

    public void confirm(long id, long proposal, LocalDate date) {
        sql.update("update crm_deal_proposal set confirmed_on = ? where deal_id = ? and id = ?", date, id, proposal);
    }

    public long addTask(long id, long user, String title, String description, LocalDate due) {
        return addTask(id, user, title, description, due, "ON_DAY");
    }

    public long addTask(long id, long user, String title, String description, LocalDate due, String dueMode) {
        return insert("insert into crm_deal_task (deal_id, assignee_id, title, description, due_on, due_mode) values (?, ?, ?, ?, ?, ?)",
                id, user, title, description, due, dueMode);
    }

    public Optional<Task> task(long deal, long task) {
        return db.sql("select " + TASK_COLUMNS + """
                        from crm_deal_task t join crm_deal d on d.id = t.deal_id join app_user a on a.id = t.assignee_id
                        where t.deal_id = :deal and t.id = :task
                        """).param("deal", deal).param("task", task).query(Task.class).optional();
    }

    public List<Option> taskMembers(Scope scope) {
        return db.sql("""
                select u.id, u.full_name as name from crm_member m join app_user u on u.id = m.user_id
                where m.team_code = :team and u.active = true order by u.full_name, u.id
                """).param("team", scope.team()).query(Option.class).list();
    }

    public List<Option> taskDeals(Scope scope) {
        return db.sql("select d.id, d.name from crm_deal d join crm_company c on c.id = d.company_id "
                        + VISIBLE + " and d.state = 'ACTIVE' order by lower(d.name), d.id")
                .params(visibility(scope)).query(Option.class).list();
    }

    public void archiveTask(long deal, long task) {
        sql.update("update crm_deal_task set archived = true where deal_id = ? and id = ?", deal, task);
    }

    public void taskStatus(long deal, long task, String status) {
        sql.update("update crm_deal_task set status = ?, done_at = null where deal_id = ? and id = ?", status, deal, task);
    }

    public void complete(long deal, long task) {
        sql.update("update crm_deal_task set status = 'DONE', done_at = current_timestamp where deal_id = ? and id = ?", deal, task);
    }

    public void next(long deal, Long task) {
        sql.update("update crm_deal set next_task_id = ?, version = version + 1, updated_at = current_timestamp where id = ?", task, deal);
    }

    public void setFlag(long id, String flag) {
        sql.update("update crm_deal set flag = ?, version = version + 1, updated_at = current_timestamp where id = ?", flag, id);
    }

    public long event(long id, EventKind kind, String author, LocalDate day, String details, String before, String after) {
        return insert("insert into crm_deal_event (deal_id, kind, author, event_on, details, old_value, new_value) values (?, ?, ?, ?, ?, ?, ?)",
                id, kind.name(), author, day, clean(details), clean(before), clean(after));
    }

    private long insert(String statement, Object... args) {
        var key = new GeneratedKeyHolder();
        db.sql(statement).params(args).update(key, "id");
        return key.getKey().longValue();
    }
}
