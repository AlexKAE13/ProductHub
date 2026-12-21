package ru.eltex.producthub.crm.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.domain.CrmData.Manager;
import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.crm.repo.SalesPlanRepository;
import ru.eltex.producthub.crm.repo.SalesPlanRepository.Paid;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;

/**
 * План и факт продаж. План задает руководитель (HEAD) на месяц в рублях: каждому менеджеру и, при желании, отделу в целом
 * (без отдельного плана отдела берется сумма планов менеджеров). Факт - только оборудование в рублях, доллар по фиксированному
 * курсу из настройки; сделка попадает в факт целиком в месяц оплаты, когда она выиграна и оплачена.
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

    private final CrmAccess access;
    private final CrmRepository members;
    private final SalesPlanRepository repo;
    private final ZoneId zone;

    public SalesPlanService(CrmAccess access, CrmRepository members, SalesPlanRepository repo,
                            @Value("${producthub.crm.zone:Asia/Novosibirsk}") String zone) {
        this.access = access;
        this.members = members;
        this.repo = repo;
        this.zone = ZoneId.of(zone);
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
        BigDecimal rate = repo.usdRate();
        Map<Long, BigDecimal> plans = repo.plans(scope.team(), month.getYear(), month.getMonthValue());
        Map<Long, BigDecimal> fact = new java.util.HashMap<>();
        int skipped = 0;
        for (Paid p : repo.paid(scope.team(), month.atDay(1), month.plusMonths(1).atDay(1))) {
            BigDecimal rub = toRub(p, rate);
            if (rub == null) {
                skipped++;
            } else {
                fact.merge(p.ownerId(), rub, BigDecimal::add);
            }
        }
        List<Line> sellers = new ArrayList<>();
        for (Manager m : members.managers(scope.team())) {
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

    /** Сумма в рублях; пусто для валюты, кроме рублей и долларов. */
    static BigDecimal toRub(Paid p, BigDecimal usdRate) {
        return switch (p.currency()) {
            case "RUB" -> p.amount();
            case "USD" -> p.amount().multiply(usdRate);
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
