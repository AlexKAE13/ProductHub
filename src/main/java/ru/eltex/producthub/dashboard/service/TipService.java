package ru.eltex.producthub.dashboard.service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriUtils;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.service.CrmAccess;
import ru.eltex.producthub.dashboard.repo.DashboardCatalogQueries;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries;
import ru.eltex.producthub.dashboard.repo.DashboardLayoutRepository;
import ru.eltex.producthub.dashboard.service.WidgetData.Tip;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;

/**
 * Подсказки системы: простые правила "порог + шаблон текста", без ИИ. Правила зависят от роли,
 * данные - от тех же прав, что и виджеты. Скрытая подсказка того же вида не показывается 7 дней.
 */
@Service
public class TipService {

    public static final int HIDE_DAYS = 7;
    /** Запрос без результатов стоит подсказки, если его искали столько раз за 30 дней. */
    static final int ZERO_QUERY_MIN = 3;
    /** Вопрос ждет ответа дольше стольких дней. */
    static final int QUESTION_WAIT_DAYS = 2;

    /** Все ключи правил: скрыть можно только подсказку с известным ключом. */
    public static final Set<String> KEYS = Set.of(
            "sales.red-overdue", "sales.registration", "sales.stalled", "sales.resume",
            "product.stale-viewed", "product.zero-query", "product.questions", "product.battlecards",
            "head.top-overdue", "head.stage-stalled", "head.owner-stale");

    private static final Locale RU = Locale.forLanguageTag("ru");

    private final CrmAccess crmAccess;
    private final DashboardCrmQueries crm;
    private final DashboardCatalogQueries kb;
    private final DashboardService summary;
    private final DashboardLayoutRepository repo;
    private final MessageSource messages;
    private final ZoneId zone;

    public TipService(CrmAccess crmAccess, DashboardCrmQueries crm, DashboardCatalogQueries kb, DashboardService summary,
                      DashboardLayoutRepository repo, MessageSource messages,
                      @Value("${producthub.crm.zone:Asia/Novosibirsk}") String zone) {
        this.crmAccess = crmAccess;
        this.crm = crm;
        this.kb = kb;
        this.summary = summary;
        this.repo = repo;
        this.messages = messages;
        this.zone = ZoneId.of(zone);
    }

    /** Подсказки для пользователя, сначала срочные. owner - чьи SKU смотрим (как в виджетах продукта). */
    public List<Tip> tips(HubUserDetails user, Long owner) {
        Set<String> hidden = repo.hiddenTips(user.getId(), LocalDateTime.now());
        Set<Role> roles = user.getRoles();
        List<Tip> out = new ArrayList<>();
        var scope = crmAccess.find(user);
        if (scope.isPresent() && (roles.contains(Role.SALES) || roles.contains(Role.HEAD))) {
            sales(scope.get(), out);
        }
        if (scope.isPresent() && scope.get().leading() && roles.contains(Role.HEAD)) {
            head(scope.get(), out);
        }
        if (roles.contains(Role.PRODUCT) || roles.contains(Role.HEAD) || roles.contains(Role.ADMIN)) {
            product(user, owner, out);
        }
        return out.stream().filter(t -> !hidden.contains(t.key()))
                .sorted(java.util.Comparator.comparingInt(t -> order(t.level()))).toList();
    }

    @Transactional
    public boolean hide(HubUserDetails user, String key) {
        if (!KEYS.contains(key)) {
            return false;
        }
        repo.hideTip(user.getId(), key, LocalDateTime.now().plusDays(HIDE_DAYS));
        return true;
    }

    private void sales(Scope scope, List<Tip> out) {
        LocalDate today = LocalDate.now(zone);
        long[] overdue = crm.overdueCount(scope, today);
        if (overdue[1] > 0) {
            out.add(new Tip("sales.red-overdue", "bad", msg("dashboard.tip.sales.red-overdue", overdue[1]),
                    msg("dashboard.tip.sales.red-overdue.action"), "/crm/deals/work?view=OVERDUE"));
        }
        var expiring = crm.registrationBetween(scope, today, today.plusDays(7), 1);
        if (!expiring.isEmpty()) {
            var d = expiring.getFirst();
            out.add(new Tip("sales.registration", "warn", msg("dashboard.tip.sales.registration", d.name(),
                    java.time.temporal.ChronoUnit.DAYS.between(today, d.dateValue())),
                    msg("dashboard.tip.sales.registration.action"), "/crm/deals/" + d.id()));
        }
        long stalled = crm.stalledCount(scope, LocalDateTime.now(zone).minusDays(WidgetService.STALL_DAYS));
        if (stalled > 0) {
            out.add(new Tip("sales.stalled", "warn", msg("dashboard.tip.sales.stalled", stalled, WidgetService.STALL_DAYS),
                    msg("dashboard.tip.sales.stalled.action"), "/crm/deals?state=ACTIVE&noNext=true"));
        }
        var resume = crm.resumeBy(scope, today, 1);
        if (!resume.isEmpty()) {
            out.add(new Tip("sales.resume", "info", msg("dashboard.tip.sales.resume", resume.getFirst().name()),
                    msg("dashboard.tip.sales.resume.action"), "/crm/deals?resumeDue=true"));
        }
    }

    private void head(Scope scope, List<Tip> out) {
        LocalDate today = LocalDate.now(zone);
        var people = crm.overdueByAssignee(scope, today);
        if (people.size() > 1 && people.getFirst().n() >= 3 && people.getFirst().n() > people.get(1).n()) {
            var p = people.getFirst();
            out.add(new Tip("head.top-overdue", "warn", msg("dashboard.tip.head.top-overdue", p.name(), p.n()),
                    msg("dashboard.tip.head.top-overdue.action"), "/crm/deals?state=ACTIVE&owner=" + p.userId()));
        }
        var stage = crm.stalledByStage(scope, LocalDateTime.now(zone).minusDays(WidgetService.STALL_DAYS));
        if (!stage.isEmpty() && stage.getFirst().n() >= 2) {
            var s = stage.getFirst();
            out.add(new Tip("head.stage-stalled", "warn", msg("dashboard.tip.head.stage-stalled", s.stageName(), s.n(),
                    WidgetService.STALL_DAYS), msg("dashboard.tip.head.stage-stalled.action"),
                    "/crm/deals?state=ACTIVE&pipeline=" + s.pipelineId() + "&stage=" + s.stageId()));
        }
    }

    private void product(HubUserDetails user, Long owner, List<Tip> out) {
        LocalDateTime now = LocalDateTime.now();
        String o = owner == null ? "" : "&owner=" + owner;
        long viewed = kb.staleViewed(owner, now, now.minusDays(7));
        if (viewed > 0) {
            out.add(new Tip("product.stale-viewed", "bad", msg("dashboard.tip.product.stale-viewed", viewed),
                    msg("dashboard.tip.product.stale-viewed.action"), "/artifacts?reviewDue=true" + o));
        }
        var zero = summary.build(owner).zeroQueries();
        if (!zero.isEmpty() && zero.getFirst().n() >= ZERO_QUERY_MIN) {
            var q = zero.getFirst();
            out.add(new Tip("product.zero-query", "warn", msg("dashboard.tip.product.zero-query", q.text(), q.n()),
                    msg("dashboard.tip.product.zero-query.action"),
                    "/search?q=" + UriUtils.encodeQueryParam(q.text(), StandardCharsets.UTF_8)));
        }
        long waiting = kb.questionsWaiting(owner, now.minusDays(QUESTION_WAIT_DAYS));
        if (waiting > 0) {
            out.add(new Tip("product.questions", "warn", msg("dashboard.tip.product.questions", waiting, QUESTION_WAIT_DAYS),
                    msg("dashboard.tip.product.questions.action"), "/tasks?type=ANSWER_QUESTION"));
        }
        if (user.getRoles().contains(Role.PRODUCT)) {
            long requests = kb.battlecardsToCount(user.getId());
            if (requests > 0) {
                out.add(new Tip("product.battlecards", "info", msg("dashboard.tip.product.battlecards", requests),
                        msg("dashboard.tip.product.battlecards.action"), "/tasks?type=REQUEST_BATTLECARD"));
            }
        }
        if (owner == null && (user.getRoles().contains(Role.HEAD) || user.getRoles().contains(Role.ADMIN))) {
            var worst = kb.qualityByOwner(now).stream().filter(q -> q.staleArtifacts() >= 5)
                    .max(java.util.Comparator.comparingLong(DashboardCatalogQueries.OwnerQuality::staleArtifacts));
            worst.ifPresent(w -> out.add(new Tip("head.owner-stale", "info", msg("dashboard.tip.head.owner-stale", w.name(),
                    w.staleArtifacts()), msg("dashboard.tip.head.owner-stale.action"), "/artifacts?reviewDue=true&owner=" + w.userId())));
        }
    }

    private static int order(String level) {
        return switch (level) {
            case "bad" -> 0;
            case "warn" -> 1;
            default -> 2;
        };
    }

    private String msg(String key, Object... args) {
        return messages.getMessage(key, args, key, RU);
    }
}
