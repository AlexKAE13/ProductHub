package ru.eltex.producthub.crm.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.domain.CrmData.Manager;
import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.DealData.ManagerCategory;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.crm.repo.SalesPlanRepository;
import ru.eltex.producthub.crm.repo.SalesPlanRepository.Expected;
import ru.eltex.producthub.crm.repo.SalesPlanRepository.Paid;
import ru.eltex.producthub.crm.repo.SalesPlanRepository.PlanRow;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;

/**
 * План и факт продаж. План задает руководитель (HEAD) на месяц в рублях: каждому менеджеру и, при желании, отделу в целом
 * (без отдельного плана отдела берется сумма планов менеджеров). Факт - только оборудование в рублях, доллар по фиксированному
 * курсу из настройки; сделка попадает в факт целиком в месяц оплаты, когда она выиграна и оплачена. Прогноз - сумма
 * неоплаченных сделок с ожидаемой датой оплаты в периоде, умноженная на вероятность по категории менеджера.
 */
@Service
public class SalesPlanService {

    /** Строка плана-факта: userId = 0 - отдел. */
    public record Line(long userId, String name, BigDecimal plan, BigDecimal fact) {
        /** Процент выполнения; пусто, если плана нет. */
        public Integer percent() {
            return plan == null || plan.signum() == 0 ? null : fact.multiply(BigDecimal.valueOf(100)).divide(plan, 0, RoundingMode.HALF_UP).intValue();
        }
    }

    /** Отдел, менеджеры и число сделок с валютой, которую нельзя перевести (не рубли и не доллары). */
    public record Report(YearMonth month, BigDecimal usdRate, Line department, List<Line> sellers, int skipped) {
    }

    /** Период страницы: месяц или квартал, в который входит month. */
    public record Period(YearMonth month, boolean quarter) {
        public YearMonth first() {
            return quarter ? month.minusMonths((month.getMonthValue() - 1) % 3) : month;
        }

        public YearMonth last() {
            return quarter ? first().plusMonths(2) : month;
        }

        public List<YearMonth> months() {
            return quarter ? List.of(first(), first().plusMonths(1), last()) : List.of(month);
        }

        public int quarterNumber() {
            return (month.getMonthValue() - 1) / 3 + 1;
        }

        public Period shift(int steps) {
            return new Period(month.plusMonths(quarter ? steps * 3L : steps), quarter);
        }
    }

    /** Цифры одного месяца в разбивке квартала. */
    public record MonthLine(YearMonth month, Line line) {
    }

    /** Предстоящая сделка: rub пусто, если суммы нет или валюту не перевести; overdue - ожидаемая дата уже прошла. */
    public record Upcoming(Expected deal, int probability, BigDecimal rub, boolean overdue) {
        public boolean counted() {
            return rub != null && !overdue;
        }

        BigDecimal weighted() {
            return rub.multiply(BigDecimal.valueOf(probability)).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }
    }

    /** Прогноз периода: взвешенная сумма, сколько сделок в ней и сколько из списка в нее не вошло. */
    public record Forecast(BigDecimal amount, int count, int skipped, List<Upcoming> deals) {
    }

    /** Страница плана: headline - цифры для плиток (отдел у руководителя и продакта, свои у менеджера). */
    public record PlanView(Period period, Report report, Line headline, List<MonthLine> months, Forecast forecast) {
    }

    private final CrmAccess access;
    private final CrmRepository members;
    private final SalesPlanRepository repo;
    private final ZoneId zone;
    private final Map<ManagerCategory, Integer> probability;

    public SalesPlanService(CrmAccess access, CrmRepository members, SalesPlanRepository repo,
                            @Value("${producthub.crm.zone:Asia/Novosibirsk}") String zone,
                            @Value("${producthub.crm.forecast.commit:90}") int commit,
                            @Value("${producthub.crm.forecast.best-case:50}") int bestCase,
                            @Value("${producthub.crm.forecast.pipeline:20}") int pipeline) {
        this.access = access;
        this.members = members;
        this.repo = repo;
        this.zone = ZoneId.of(zone);
        this.probability = Map.of(ManagerCategory.COMMIT, commit, ManagerCategory.BEST_CASE, bestCase,
                ManagerCategory.PIPELINE, pipeline);
    }

    public YearMonth currentMonth() {
        return YearMonth.now(zone);
    }

    public BigDecimal usdRate() {
        return repo.usdRate();
    }

    /** Менеджер видит свой план и факт, руководитель и продакт - всех и отдел. */
    public Report report(HubUserDetails user, YearMonth month) {
        Scope scope = access.require(user);
        return report(scope, month);
    }

    public Report report(Scope scope, YearMonth month) {
        return monthly(scope, List.of(month), repo.usdRate()).get(0);
    }

    /** Все данные страницы плана за месяц или квартал. Число запросов не зависит от числа месяцев и сделок. */
    @Transactional(readOnly = true)
    public PlanView view(HubUserDetails user, Period period) {
        Scope scope = access.require(user);
        BigDecimal rate = repo.usdRate();
        List<Report> monthly = monthly(scope, period.months(), rate);
        Report report = monthly.size() == 1 ? monthly.get(0) : total(period, monthly);
        List<MonthLine> months = monthly.stream().map(r -> new MonthLine(r.month(), headline(scope, r))).toList();
        return new PlanView(period, report, headline(scope, report), months, forecast(scope, period, rate));
    }

    private static Line headline(Scope scope, Report report) {
        return scope.leading() ? report.department()
                : report.sellers().stream().findFirst().orElse(new Line(scope.userId(), "", null, BigDecimal.ZERO));
    }

    private Forecast forecast(Scope scope, Period period, BigDecimal rate) {
        LocalDate today = today();
        List<Upcoming> deals = repo.expected(scope.team(), scope.leading() ? null : scope.userId(), period.first().atDay(1),
                period.last().plusMonths(1).atDay(1)).stream()
                .map(d -> new Upcoming(d, d.won() ? 100 : probability.get(d.category()),
                        d.amount() == null ? null : toRub(d.currency(), d.amount(), rate), d.expectedOn().isBefore(today)))
                .toList();
        List<Upcoming> counted = deals.stream().filter(Upcoming::counted).toList();
        return new Forecast(counted.stream().map(Upcoming::weighted).reduce(BigDecimal.ZERO, BigDecimal::add), counted.size(),
                deals.size() - counted.size(), deals);
    }

    /** Отчеты по идущим подряд месяцам одним набором запросов. */
    private List<Report> monthly(Scope scope, List<YearMonth> months, BigDecimal rate) {
        YearMonth first = months.get(0);
        YearMonth last = months.get(months.size() - 1);
        List<PlanRow> plans = repo.plans(scope.team(), first, last);
        List<Paid> paid = repo.paid(scope.team(), first.atDay(1), last.plusMonths(1).atDay(1));
        List<Manager> managers = members.managers(scope.team());
        return months.stream().map(month -> report(scope, month, rate, managers,
                plans.stream().filter(p -> p.month().equals(month)).collect(Collectors.toMap(PlanRow::userId, PlanRow::amount)),
                paid.stream().filter(p -> YearMonth.from(p.paidOn()).equals(month)).toList())).toList();
    }

    private static Report report(Scope scope, YearMonth month, BigDecimal rate, List<Manager> managers, Map<Long, BigDecimal> plans,
                                 List<Paid> paid) {
        Map<Long, BigDecimal> fact = new HashMap<>();
        int skipped = 0;
        for (Paid p : paid) {
            BigDecimal rub = toRub(p.currency(), p.amount(), rate);
            if (rub == null) {
                skipped++;
            } else {
                fact.merge(p.ownerId(), rub, BigDecimal::add);
            }
        }
        List<Line> sellers = new ArrayList<>();
        for (Manager m : managers) {
            if (!scope.leading() && m.id() != scope.userId()) {
                continue;
            }
            BigDecimal plan = plans.get(m.id());
            BigDecimal f = fact.getOrDefault(m.id(), BigDecimal.ZERO);
            if (plan != null || f.signum() > 0 || scope.leading()) {
                sellers.add(new Line(m.id(), m.fullName(), plan, f));
            }
        }
        BigDecimal sum = plans.entrySet().stream().filter(e -> e.getKey() != 0).map(Map.Entry::getValue).reduce(BigDecimal::add)
                .orElse(null);
        BigDecimal deptPlan = plans.containsKey(0L) ? plans.get(0L) : sum;
        BigDecimal deptFact = fact.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Report(month, rate, new Line(0, "", deptPlan, deptFact), sellers, skipped);
    }

    /** Итог квартала: суммы месячных отчетов. План отдела складывается из планов отдела по месяцам. */
    private static Report total(Period period, List<Report> monthly) {
        Map<Long, Line> sellers = new LinkedHashMap<>();
        monthly.stream().flatMap(r -> r.sellers().stream()).forEach(l -> sellers.merge(l.userId(), l, SalesPlanService::add));
        return new Report(period.first(), monthly.get(0).usdRate(),
                monthly.stream().map(Report::department).reduce(SalesPlanService::add).orElseThrow(),
                List.copyOf(sellers.values()), monthly.stream().mapToInt(Report::skipped).sum());
    }

    private static Line add(Line a, Line b) {
        BigDecimal plan = a.plan() == null ? b.plan() : b.plan() == null ? a.plan() : a.plan().add(b.plan());
        return new Line(a.userId(), a.name(), plan, a.fact().add(b.fact()));
    }

    /** Сумма в рублях; пусто для валюты, кроме рублей и долларов. */
    static BigDecimal toRub(String currency, BigDecimal amount, BigDecimal usdRate) {
        return switch (currency) {
            case "RUB" -> amount;
            case "USD" -> amount.multiply(usdRate);
            default -> null;
        };
    }

    /** План задает только руководитель отдела. Пустая сумма удаляет план. userId = 0 - план отдела. */
    @Transactional
    public void setPlan(HubUserDetails user, long userId, YearMonth month, BigDecimal amount) {
        Scope scope = requireHead(user);
        if (userId != 0 && members.manager(scope.team(), userId).isEmpty()) {
            throw new CrmRuleException("crm.error.manager");
        }
        if (amount != null && amount.signum() < 0) {
            throw new CrmRuleException("crm.plan.error.amount");
        }
        repo.savePlan(scope.team(), userId, month.getYear(), month.getMonthValue(), amount);
    }

    @Transactional
    public void setUsdRate(HubUserDetails user, BigDecimal rate) {
        requireHead(user);
        if (rate == null || rate.signum() <= 0 || rate.compareTo(BigDecimal.valueOf(10_000)) > 0) {
            throw new CrmRuleException("crm.plan.error.rate");
        }
        repo.setUsdRate(rate);
    }

    public boolean canEditPlan(HubUserDetails user) {
        return user != null && user.getRoles().contains(Role.HEAD) && access.find(user).isPresent();
    }

    private Scope requireHead(HubUserDetails user) {
        Scope scope = access.require(user);
        if (!user.getRoles().contains(Role.HEAD)) {
            throw new AccessDeniedException("Sales plan is set by the head of department");
        }
        return scope;
    }

    public LocalDate today() {
        return LocalDate.now(zone);
    }
}
