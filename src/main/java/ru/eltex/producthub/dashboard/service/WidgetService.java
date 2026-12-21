package ru.eltex.producthub.dashboard.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.service.CrmAccess;
import ru.eltex.producthub.crm.service.SalesPlanService;
import ru.eltex.producthub.dashboard.repo.DashboardCatalogQueries;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries.DealRow;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries.Money;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries.OwnerRow;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries.StageRow;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries.TaskRow;
import ru.eltex.producthub.dashboard.service.WidgetCatalog.Def;
import ru.eltex.producthub.dashboard.service.WidgetData.Cell;
import ru.eltex.producthub.dashboard.service.WidgetData.Kpi;
import ru.eltex.producthub.dashboard.service.WidgetData.Link;
import ru.eltex.producthub.dashboard.service.WidgetData.Row;
import ru.eltex.producthub.dashboard.service.WidgetData.Table;
import ru.eltex.producthub.notify.service.NotificationService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;

/**
 * Содержимое виджетов дашборда. Права проверяются здесь, при расчете каждого виджета: виджет без прав
 * показывает "Нет доступа" и не ломает страницу. Данные CRM ограничены той же видимостью, что в реестре сделок,
 * данные базы знаний - SKU продакта (руководитель и администратор видят всех).
 */
@Service
public class WidgetService {

    /** Сделка "зависла", если столько дней нет движения. */
    public static final int STALL_DAYS = 14;
    static final int LIST = WidgetData.FETCH;
    static final int ROWS = WidgetData.ROWS;
    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM");

    private final WidgetCatalog catalog;
    private final DashboardService summary;
    private final DashboardCrmQueries crm;
    private final DashboardCatalogQueries kb;
    private final CrmAccess crmAccess;
    private final NotificationService notifications;
    private final SalesPlanService plans;
    private final TipService tips;
    private final TrendWidgets trends;
    private final MessageSource messages;
    private final ZoneId zone;

    public WidgetService(WidgetCatalog catalog, DashboardService summary, DashboardCrmQueries crm, DashboardCatalogQueries kb,
                         CrmAccess crmAccess, NotificationService notifications, SalesPlanService plans, TipService tips, TrendWidgets trends,
                         MessageSource messages,
                         @Value("${producthub.crm.zone:Asia/Novosibirsk}") String zone) {
        this.catalog = catalog;
        this.summary = summary;
        this.crm = crm;
        this.kb = kb;
        this.crmAccess = crmAccess;
        this.notifications = notifications;
        this.plans = plans;
        this.tips = tips;
        this.trends = trends;
        this.messages = messages;
        this.zone = ZoneId.of(zone);
    }

    /** Пусто, если виджета с таким id нет. */
    public Optional<WidgetData> render(String id, HubUserDetails user, Long requestedOwner) {
        return render(id, user, requestedOwner, Period.MONTH);
    }

    /** Виджеты динамики считаются за выбранный период, остальные его не учитывают. */
    public Optional<WidgetData> render(String id, HubUserDetails user, Long requestedOwner, Period period) {
        Optional<Def> def = catalog.find(id);
        if (def.isEmpty()) {
            return Optional.empty();
        }
        if (!catalog.allowed(user, def.get())) {
            return Optional.of(WidgetData.denied(id));
        }
        Long owner = summary.scopeFor(user, requestedOwner);
        return Optional.of(switch (id) {
            case "tips" -> WidgetData.tips(id, tips.tips(user, owner), msg("dashboard.tips.none"));
            case "deals-open", "deal-tasks-overdue", "deals-no-next", "deals-stalled", "deal-tasks-week", "deals-funnel",
                 "deals-flagged", "deals-resume", "deals-registration", "deals-proposals", "team-summary",
                 "deal-overdue-by-person", "plan-fact", "plan-by-seller" -> sales(id, crmAccess.require(user));
            case "trend-summary", "trend-new", "trend-moves", "trend-won" ->
                    trends.render(id, crmAccess.require(user), period, LocalDate.now(zone));
            case "my-tasks" -> myTasks(id, user);
            case "my-questions" -> myQuestions(id, user);
            case "my-battlecards" -> myBattlecards(id, user);
            case "notifications" -> unread(id, user);
            case "quick" -> quick(id, user);
            case "review-soon" -> reviewSoon(id, owner);
            case "battlecards-to-me" -> battlecardsToMe(id, user);
            case "kb-by-owner" -> kbByOwner(id);
            default -> product(id, owner, user.getId());
        });
    }

    // ------------------------------------------------------------ продажи

    private WidgetData sales(String id, Scope scope) {
        LocalDate today = LocalDate.now(zone);
        LocalDateTime quiet = LocalDateTime.now(zone).minusDays(STALL_DAYS);
        return switch (id) {
            case "deals-open" -> {
                long n = crm.openCount(scope);
                String sum = money(crm.openAmounts(scope));
                List<Row> biggest = crm.biggestOpen(scope, ROWS).stream().map(d -> new Row(d.name(), d.companyName(),
                        money(List.of(new Money(d.currency(), d.amount()))), "/crm/deals/" + d.id(), "", 0)).toList();
                yield WidgetData.kpi(id, new Kpi(String.valueOf(n), sum.isEmpty() ? msg("dashboard.w.deals-open.sub")
                        : msg("dashboard.w.deals-open.sum", sum), "/crm/deals?state=ACTIVE&sort=AMOUNT", ""), biggest, null);
            }
            case "deal-tasks-overdue" -> {
                long[] n = crm.overdueCount(scope, today);
                List<Row> rows = crm.overdueTasks(scope, today, ROWS).stream().map(t -> taskRow(t, today)).toList();
                String sub = n[1] > 0 ? msg("dashboard.w.deal-tasks-overdue.red", n[1]) : msg("dashboard.w.deal-tasks-overdue.sub");
                yield WidgetData.kpi(id, new Kpi(String.valueOf(n[0]), sub, "/crm/deals/work?view=OVERDUE", n[0] > 0 ? "bad" : "ok"),
                        rows, null);
            }
            case "deals-no-next" -> {
                long n = crm.noNextCount(scope);
                yield WidgetData.kpi(id, new Kpi(String.valueOf(n), msg("dashboard.w.deals-no-next.sub"),
                        "/crm/deals?state=ACTIVE&noNext=true", n > 0 ? "warn" : "ok"),
                        crm.noNext(scope, ROWS).stream().map(d -> dealRow(d, null, "")).toList(), null);
            }
            case "deals-stalled" -> {
                long n = crm.stalledCount(scope, quiet);
                yield WidgetData.kpi(id, new Kpi(String.valueOf(n), msg("dashboard.w.deals-stalled.sub", STALL_DAYS), null,
                        n > 0 ? "warn" : "ok"), crm.stalled(scope, quiet, ROWS).stream()
                        .map(d -> dealRow(d, msg("dashboard.since", d.dateValue().format(DAY)), "")).toList(), null);
            }
            case "deal-tasks-week" -> WidgetData.list(id, crm.tasksBetween(scope, today, today.plusDays(7), LIST).stream()
                    .map(t -> taskRow(t, today)).toList(), "/crm/deals/work?view=ALL", msg("dashboard.w.deal-tasks-week.empty"));
            case "deals-funnel" -> funnel(id, scope);
            case "deals-flagged" -> WidgetData.list(id, crm.flagged(scope, LIST).stream()
                    .map(d -> dealRow(d, msg("crm.deal.flag." + d.flag()), "RED".equals(d.flag()) ? "bad" : "warn")).toList(),
                    "/crm/deals?state=ACTIVE", msg("dashboard.w.deals-flagged.empty"));
            case "deals-resume" -> WidgetData.list(id, crm.resumeBy(scope, today.plusDays(7), LIST).stream()
                    .map(d -> dealRow(d, day(d.dateValue(), today), d.dateValue().isAfter(today) ? "" : "warn")).toList(),
                    "/crm/deals?resumeDue=true", msg("dashboard.w.deals-resume.empty"));
            case "deals-registration" -> WidgetData.list(id, crm.registrationBetween(scope, today, today.plusDays(30), LIST).stream()
                    .map(d -> dealRow(d, day(d.dateValue(), today), d.dateValue().isAfter(today.plusDays(7)) ? "warn" : "bad")).toList(),
                    "/crm/deals?registrationThrough=" + today.plusDays(30), msg("dashboard.w.deals-registration.empty"));
            case "deals-proposals" -> {
                var p = crm.proposals(scope, today.minusDays(STALL_DAYS));
                List<Row> waiting = crm.waitingProposals(scope, ROWS).stream().map(w -> new Row(w.dealName(), w.edition(),
                        day(w.sentOn(), today), "/crm/deals/" + w.dealId(), w.sentOn().isBefore(today.minusDays(STALL_DAYS)) ? "warn" : "",
                        0)).toList();
                yield WidgetData.nums(id, List.of(
                        new Cell(String.valueOf(p.sent()), msg("dashboard.w.deals-proposals.sent"), null, ""),
                        new Cell(String.valueOf(p.confirmed()), msg("dashboard.w.deals-proposals.confirmed"), null, ""),
                        new Cell(String.valueOf(p.waiting()), msg("dashboard.w.deals-proposals.waiting"), null, ""),
                        new Cell(String.valueOf(p.waitingLong()), msg("dashboard.w.deals-proposals.long", STALL_DAYS), null,
                                p.waitingLong() > 0 ? "warn" : "")), waiting, "/crm/deals?state=ACTIVE");
            }
            case "team-summary" -> teamSummary(id, scope, today, quiet);
            case "plan-fact" -> planFact(id, scope);
            case "plan-by-seller" -> planBySeller(id, scope);
            case "deal-overdue-by-person" -> {
                var people = crm.overdueByAssignee(scope, today);
                long max = people.stream().mapToLong(DashboardCrmQueries.PersonCount::n).max().orElse(0);
                yield WidgetData.bars(id, people.stream().limit(10).map(p -> new Row(p.name(), null, String.valueOf(p.n()),
                        "/crm/deals/work?view=OVERDUE", "bad", WidgetData.pct(p.n(), max))).toList(), "/crm/deals/work?view=OVERDUE",
                        msg("dashboard.w.deal-overdue-by-person.empty"));
            }
            default -> throw new IllegalArgumentException(id);
        };
    }

    private WidgetData funnel(String id, Scope scope) {
        // строки приходят по одной на этап и валюту: собираем этап целиком
        Map<Long, long[]> counts = new LinkedHashMap<>();
        Map<Long, StageRow> stages = new LinkedHashMap<>();
        Map<Long, List<Money>> sums = new LinkedHashMap<>();
        List<StageRow> rows = crm.funnel(scope);
        long pipelines = rows.stream().map(StageRow::pipelineId).distinct().count();
        for (StageRow r : rows) {
            stages.putIfAbsent(r.stageId(), r);
            counts.computeIfAbsent(r.stageId(), k -> new long[1])[0] += r.n();
            if (r.amount() != null) {
                sums.computeIfAbsent(r.stageId(), k -> new ArrayList<>()).add(new Money(r.currency(), r.amount()));
            }
        }
        long max = counts.values().stream().mapToLong(c -> c[0]).max().orElse(0);
        List<Row> out = new ArrayList<>();
        stages.forEach((stage, r) -> {
            long n = counts.get(stage)[0];
            String title = pipelines > 1 ? r.pipelineName() + ": " + r.stageName() : r.stageName();
            out.add(new Row(title, money(sums.getOrDefault(stage, List.of())), String.valueOf(n),
                    "/crm/deals?state=ACTIVE&pipeline=" + r.pipelineId() + "&stage=" + stage, "", WidgetData.pct(n, max)));
        });
        return WidgetData.bars(id, out, "/crm/deals?board=true", msg("dashboard.w.deals-funnel.empty"));
    }

    private WidgetData teamSummary(String id, Scope scope, LocalDate today, LocalDateTime quiet) {
        record Acc(String name, long[] n, List<Money> sums) {
        }
        Map<Long, Acc> people = new LinkedHashMap<>();
        for (OwnerRow r : crm.byOwner(scope, quiet)) {
            Acc a = people.computeIfAbsent(r.ownerId(), k -> new Acc(r.ownerName(), new long[4], new ArrayList<>()));
            a.n()[0] += r.open();
            a.n()[1] += r.noNext();
            a.n()[2] += r.stalled();
            if (r.amount() != null) {
                a.sums().add(new Money(r.currency(), r.amount()));
            }
        }
        for (var p : crm.overdueByAssignee(scope, today)) {
            people.computeIfAbsent(p.userId(), k -> new Acc(p.name(), new long[4], new ArrayList<>())).n()[3] = p.n();
        }
        List<List<Cell>> rows = new ArrayList<>();
        people.forEach((userId, a) -> {
            String deals = "/crm/deals?state=ACTIVE&owner=" + userId;
            rows.add(List.of(new Cell(a.name(), null, deals, ""),
                    new Cell(String.valueOf(a.n()[0]), null, deals, ""),
                    new Cell(money(a.sums()), null, null, ""),
                    new Cell(String.valueOf(a.n()[3]), null, null, a.n()[3] > 0 ? "bad" : "ok"),
                    new Cell(String.valueOf(a.n()[1]), null, deals + "&noNext=true", a.n()[1] > 0 ? "warn" : "ok"),
                    new Cell(String.valueOf(a.n()[2]), null, null, a.n()[2] > 0 ? "warn" : "ok")));
        });
        List<String> head = List.of(msg("dashboard.w.team-summary.manager"), msg("dashboard.w.team-summary.open"),
                msg("dashboard.w.team-summary.amount"), msg("dashboard.w.team-summary.overdue"), msg("dashboard.w.team-summary.noNext"),
                msg("dashboard.w.team-summary.stalled"));
        return WidgetData.table(id, new Table(head, rows, 3), "/crm/deals?state=ACTIVE", msg("dashboard.w.team-summary.empty"));
    }

    /** План и факт текущего месяца: у руководителя - отдел, у менеджера - он сам. Только оборудование, рубли. */
    private WidgetData planFact(String id, Scope scope) {
        var report = plans.report(scope, plans.currentMonth());
        var line = scope.leading() ? report.department()
                : report.sellers().stream().findFirst().orElse(report.department());
        Integer pct = line.percent();
        String sub = pct == null ? msg("dashboard.w.plan-fact.none")
                : msg("dashboard.w.plan-fact.line", rub(line.fact()), rub(line.plan()));
        List<Row> rows = scope.leading() ? report.sellers().stream().filter(l -> l.plan() != null || l.fact().signum() > 0)
                .map(l -> new Row(l.name(), null, l.percent() == null ? rub(l.fact()) : l.percent() + "%", "/crm/plan",
                        l.percent() != null && l.percent() >= 100 ? "ok" : "", l.percent() == null ? 0 : Math.min(100, l.percent())))
                .limit(ROWS).toList() : List.of();
        return WidgetData.kpi(id, new Kpi(pct == null ? rub(line.fact()) : pct + "%", sub, "/crm/plan",
                pct != null && pct >= 100 ? "ok" : ""), rows, "/crm/plan");
    }

    private WidgetData planBySeller(String id, Scope scope) {
        var report = plans.report(scope, plans.currentMonth());
        List<List<Cell>> rows = new ArrayList<>();
        for (var l : report.sellers()) {
            if (l.plan() == null && l.fact().signum() == 0) {
                continue;
            }
            Integer pct = l.percent();
            rows.add(List.of(new Cell(l.name(), null, null, ""), new Cell(l.plan() == null ? "" : rub(l.plan()), null, null, ""),
                    new Cell(rub(l.fact()), null, null, ""),
                    new Cell(pct == null ? "" : pct + "%", null, null, pct != null && pct >= 100 ? "ok" : "")));
        }
        List<String> head = List.of(msg("dashboard.w.plan-by-seller.manager"), msg("dashboard.w.plan-by-seller.plan"),
                msg("dashboard.w.plan-by-seller.fact"), msg("dashboard.w.plan-by-seller.percent"));
        return WidgetData.table(id, new Table(head, rows, 3), "/crm/plan", msg("dashboard.w.plan-by-seller.empty"));
    }

    private static String rub(java.math.BigDecimal v) {
        return v == null ? "0" : String.format(RU, "%,.0f", v).replace('\u00a0', ' ');
    }

    private Row taskRow(TaskRow t, LocalDate today) {
        String level = t.dueOn().isBefore(today) ? "bad" : t.dueOn().isEqual(today) ? "warn" : "";
        return new Row(t.title(), t.dealName(), day(t.dueOn(), today), "/crm/deals/" + t.dealId(), level, 0);
    }

    private static Row dealRow(DealRow d, String right, String level) {
        return new Row(d.name(), d.companyName(), right, "/crm/deals/" + d.id(), level, 0);
    }

    // ------------------------------------------------------------ продукт

    private WidgetData product(String id, Long owner, long me) {
        Dashboard d = summary.build(owner);
        String o = owner == null ? "" : "&owner=" + owner;
        // Пустая выборка - не результат: "0%" и зеленый "0" показываются только когда SKU или материалы в выборке есть.
        boolean noSkus = d.skuTotal() == 0;
        boolean noArtifacts = d.artifactTotal() == 0;
        String whose = owner == null ? "all" : owner == me ? "own" : "picked";
        String noSkusText = msg("dashboard.nodata.skus." + whose);
        String noArtifactsText = msg("dashboard.nodata.artifacts." + whose);
        return switch (id) {
            case "artifacts-stale" -> noArtifacts ? noData(id, noArtifactsText, "/artifacts")
                    : WidgetData.kpi(id, new Kpi(String.valueOf(d.staleArtifacts()), msg("dashboard.w.artifacts-stale.sub"),
                    "/artifacts?reviewDue=true" + o, d.staleArtifacts() > 0 ? "bad" : "ok"),
                    d.staleArtifactList().stream().limit(ROWS).map(i -> new Row(i.title(), null, date(i.sub()), i.url(), "", 0)).toList(), null);
            case "skus-stale" -> noSkus ? noData(id, noSkusText, "/catalog")
                    : WidgetData.kpi(id, new Kpi(String.valueOf(d.staleSkus()), msg("dashboard.w.skus-stale.sub"),
                    "/catalog?reviewDue=true&includeEol=true" + o, d.staleSkus() > 0 ? "warn" : "ok"),
                    d.staleSkuList().stream().limit(ROWS).map(i -> new Row(i.title(), null, date(i.sub()), i.url(), "", 0)).toList(), null);
            case "completeness" -> noSkus ? noData(id, noSkusText, "/catalog")
                    : WidgetData.kpi(id, new Kpi(Math.round(d.avgCompleteness()) + "%",
                    msg("dashboard.w.completeness.sub", d.skuTotal()), "/catalog?includeEol=true" + o, ""),
                    d.weakestSkus().stream().limit(ROWS).map(i -> new Row(i.title(), i.sub(), i.n() + "%", i.url(),
                            i.n() < 50 ? "bad" : i.n() < 80 ? "warn" : "", 0)).toList(), null);
            case "questions-open" -> WidgetData.kpi(id, new Kpi(String.valueOf(d.openQuestions()), d.avgAnswerHours() == null
                    ? msg("dashboard.questions.none") : msg("dashboard.w.questions-open.sub", hours(d.avgAnswerHours())),
                    "/tasks?assignee=all&type=ANSWER_QUESTION", d.openQuestions() > 0 ? "warn" : owner != null && noSkus ? "" : "ok"),
                    kb.openQuestions(owner, ROWS).stream().map(q -> new Row(shorten(q.text()), null, q.date().format(DAY),
                            "/tasks?type=ANSWER_QUESTION", q.date().isBefore(LocalDate.now().minusDays(2)) ? "warn" : "", 0)).toList(), null);
            case "weakest" -> WidgetData.bars(id, d.weakestSkus().stream().limit(8)
                    .map(i -> new Row(i.title(), i.sub(), i.n() + "%", i.url(), "", (int) i.n())).toList(),
                    "/catalog?sort=completeness" + o, noSkus ? noSkusText : msg("dashboard.empty"));
            case "lifecycle" -> {
                long max = d.skuByStatus().stream().mapToLong(Dashboard.Count::n).max().orElse(0);
                yield WidgetData.bars(id, d.skuByStatus().stream().map(c -> new Row(msg("lifecycle." + c.key()), null,
                        String.valueOf(c.n()), "/catalog?includeEol=true&status=" + c.key() + o, "", WidgetData.pct(c.n(), max))).toList(),
                        "/catalog?includeEol=true" + o, noSkus ? noSkusText : msg("dashboard.empty"));
            }
            case "languages" -> {
                long max = d.byLanguage().stream().mapToLong(Dashboard.Count::n).max().orElse(0);
                yield WidgetData.bars(id, d.byLanguage().stream().map(c -> new Row(msg("language." + c.key()), null,
                        String.valueOf(c.n()), "/artifacts?language=" + c.key() + o, "", WidgetData.pct(c.n(), max))).toList(),
                        null, noArtifacts ? noArtifactsText : msg("dashboard.empty"));
            }
            case "zero-queries" -> WidgetData.list(id, d.zeroQueries().stream().limit(8).map(p -> new Row(p.text(), null,
                    String.valueOf(p.n()), search(p.text()), "", 0)).toList(), null, msg("dashboard.empty"));
            case "top-queries" -> WidgetData.list(id, d.topQueries().stream().limit(8).map(p -> new Row(p.text(), null,
                    String.valueOf(p.n()), search(p.text()), "", 0)).toList(), null, msg("dashboard.empty"));
            case "top-skus" -> {
                long max = d.topSkus().stream().mapToLong(Dashboard.Item::n).max().orElse(0);
                yield WidgetData.bars(id, d.topSkus().stream().limit(8).map(i -> new Row(i.title(), null, String.valueOf(i.n()),
                        i.url(), "", WidgetData.pct(i.n(), max))).toList(), null, msg("dashboard.empty"));
            }
            default -> throw new IllegalArgumentException(id);
        };
    }

    /** Выборка пуста: вместо цифры "нет данных", без цвета статуса, с причиной и переходом. */
    private WidgetData noData(String id, String reason, String url) {
        return WidgetData.kpi(id, new Kpi(msg("dashboard.nodata"), reason, url, "none"), List.of(), null);
    }

    private WidgetData reviewSoon(String id, Long owner) {
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        return WidgetData.list(id, kb.reviewSoon(owner, now, now.plusDays(14), LIST).stream()
                .map(a -> new Row(a.title(), null, day(a.date(), today), "/artifacts/" + a.id(), "", 0)).toList(),
                null, msg("dashboard.w.review-soon.empty"));
    }

    private WidgetData battlecardsToMe(String id, HubUserDetails user) {
        return WidgetData.list(id, kb.battlecardsTo(user.getId(), LIST).stream()
                .map(b -> new Row(b.model() + vendor(b), b.author(), msg("bcRequestStatus." + b.status()), sku(b.model()),
                        "NEW".equals(b.status()) ? "info" : "", 0)).toList(), "/tasks?type=REQUEST_BATTLECARD",
                msg("dashboard.w.battlecards-to-me.empty"));
    }

    private WidgetData kbByOwner(String id) {
        var rows = kb.qualityByOwner(LocalDateTime.now()).stream().map(q -> List.of(
                new Cell(q.name(), null, "/dashboard?owner=" + q.userId(), ""),
                new Cell(String.valueOf(q.skus()), null, "/catalog?includeEol=true&owner=" + q.userId(), ""),
                new Cell(Math.round(q.completeness()) + "%", null, null, q.completeness() >= 80 ? "ok" : q.completeness() >= 50 ? "warn" : "bad"),
                new Cell(String.valueOf(q.staleArtifacts()), null, "/artifacts?reviewDue=true&owner=" + q.userId(),
                        q.staleArtifacts() > 0 ? "bad" : "ok"),
                new Cell(String.valueOf(q.openQuestions()), null, null, q.openQuestions() > 0 ? "warn" : "ok"))).toList();
        return WidgetData.table(id, new Table(List.of(msg("dashboard.owner"), "SKU", msg("dashboard.kb.completeness"),
                msg("dashboard.kb.stale"), msg("dashboard.kb.questions")), rows, 3), null, msg("dashboard.empty"));
    }

    // ------------------------------------------------------------ для всех

    private WidgetData myTasks(String id, HubUserDetails user) {
        LocalDate today = LocalDate.now();
        long[] n = kb.myTaskCounts(user.getId(), today);
        List<Row> rows = kb.myTasks(user.getId(), ROWS).stream().map(t -> new Row(t.title(), msg("taskStatus." + t.status()),
                t.due() == null ? "" : day(t.due(), today), "/tasks/" + t.id(),
                t.due() != null && t.due().isBefore(today) ? "bad" : "", 0)).toList();
        String sub = n[1] > 0 ? msg("dashboard.w.my-tasks.overdue", n[0], n[1]) : msg("dashboard.w.my-tasks.sub", n[0]);
        return WidgetData.kpi(id, new Kpi(String.valueOf(n[0]), sub, "/tasks", n[1] > 0 ? "bad" : ""), rows, "/tasks");
    }

    private WidgetData myQuestions(String id, HubUserDetails user) {
        return WidgetData.list(id, kb.myQuestions(user.getId(), LIST).stream().map(q -> new Row(shorten(q.text()), null,
                msg("qaStatus." + q.status()), "/questions/my", "NEW".equals(q.status()) || "IN_PROGRESS".equals(q.status()) ? "warn"
                        : "ANSWERED".equals(q.status()) ? "ok" : "", 0)).toList(), "/questions/my", msg("dashboard.w.my-questions.empty"));
    }

    private WidgetData myBattlecards(String id, HubUserDetails user) {
        return WidgetData.list(id, kb.battlecardsBy(user.getId(), LIST).stream().map(b -> new Row(b.model() + vendor(b), null,
                msg("bcRequestStatus." + b.status()), sku(b.model()), "DONE".equals(b.status()) ? "ok" : "", 0)).toList(),
                null, msg("dashboard.w.my-battlecards.empty"));
    }

    private WidgetData unread(String id, HubUserDetails user) {
        long n = notifications.unreadCount(user);
        List<Row> rows = notifications.latest(user).stream().limit(ROWS).map(x -> new Row(x.title(), x.summary(),
                x.createdAt().toLocalDate().format(DAY), "/notifications/" + x.id() + "/open", x.unread() ? "info" : "", 0)).toList();
        return WidgetData.kpi(id, new Kpi(String.valueOf(n), msg("dashboard.w.notifications.sub"), "/notifications",
                n > 0 ? "warn" : ""), rows, "/notifications");
    }

    private WidgetData quick(String id, HubUserDetails user) {
        List<Link> links = new ArrayList<>();
        if (crmAccess.find(user).isPresent()) {
            links.add(new Link(msg("dashboard.quick.deal"), "/crm/deals/new"));
            links.add(new Link(msg("dashboard.quick.work"), "/crm/deals/work"));
        }
        if (user.getRoles().contains(Role.PRODUCT) || user.getRoles().contains(Role.ADMIN)) {
            links.add(new Link(msg("dashboard.quick.upload"), "/artifacts/upload"));
        }
        links.add(new Link(msg("dashboard.quick.catalog"), "/catalog"));
        links.add(new Link(msg("dashboard.quick.questions"), "/questions/my"));
        links.add(new Link(msg("dashboard.quick.tasks"), "/tasks"));
        return WidgetData.links(id, links);
    }

    // ------------------------------------------------------------ мелочи

    private String msg(String key, Object... args) {
        return messages.getMessage(key, args, key, RU);
    }

    private String day(LocalDate date, LocalDate today) {
        if (date.isEqual(today)) {
            return msg("dashboard.today");
        }
        if (date.isEqual(today.plusDays(1))) {
            return msg("dashboard.tomorrow");
        }
        return date.format(DAY);
    }

    private static String date(String iso) {
        try {
            return LocalDate.parse(iso).format(DAY);
        } catch (RuntimeException e) {
            return iso;
        }
    }

    private String hours(double h) {
        return h < 48 ? Math.round(h) + " " + msg("dashboard.hours") : Math.round(h / 24) + " " + msg("dashboard.days");
    }

    private static String vendor(DashboardCatalogQueries.SkuRequest b) {
        String v = ((b.vendor() == null ? "" : b.vendor()) + " " + (b.vendorModel() == null ? "" : b.vendorModel())).strip();
        return v.isEmpty() ? "" : " vs " + v;
    }

    private static String shorten(String s) {
        String t = s == null ? "" : s.strip().replaceAll("\\s+", " ");
        return t.length() > 90 ? t.substring(0, 89) + "…" : t;
    }

    static String sku(String model) {
        return "/sku/" + UriUtils.encodePath(model, StandardCharsets.UTF_8);
    }

    private static String search(String q) {
        return UriComponentsBuilder.fromPath("/search").queryParam("q", q).build().encode().toUriString();
    }

    /** Суммы по валютам коротко: "18,4 млн RUB; 120 тыс. USD". */
    String money(List<Money> sums) {
        Map<String, BigDecimal> byCurrency = new LinkedHashMap<>();
        for (Money m : sums) {
            if (m.amount() != null && m.currency() != null && !m.currency().isBlank()) {
                byCurrency.merge(m.currency(), m.amount(), BigDecimal::add);
            }
        }
        List<String> parts = new ArrayList<>();
        byCurrency.forEach((currency, amount) -> parts.add(amount(amount) + " " + currency));
        return String.join("; ", parts);
    }

    private String amount(BigDecimal a) {
        DecimalFormat f = new DecimalFormat("#,##0.#", DecimalFormatSymbols.getInstance(RU));
        if (a.compareTo(BigDecimal.valueOf(1_000_000)) >= 0) {
            return f.format(a.divide(BigDecimal.valueOf(1_000_000), 1, RoundingMode.HALF_UP)) + " " + msg("dashboard.mln");
        }
        if (a.compareTo(BigDecimal.valueOf(1_000)) >= 0) {
            return f.format(a.divide(BigDecimal.valueOf(1_000), 0, RoundingMode.HALF_UP)) + " " + msg("dashboard.thousand");
        }
        return f.format(a.setScale(0, RoundingMode.HALF_UP));
    }
}
