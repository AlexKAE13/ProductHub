package ru.eltex.producthub.dashboard.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import ru.eltex.producthub.crm.service.CrmAccess;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;

/**
 * Каталог виджетов дашборда и шаблоны раскладки по ролям.
 * Виджет доступен, только если пользователь и так видит его данные в системе: дашборд не дает новых прав.
 */
@Component
public class WidgetCatalog {

    /** Размер на сетке: S - одна клетка, M - две клетки в ширину, L - квадрат 2 x 2 (по высоте как две S). */
    public enum Size { S, M, L }

    /** Группа в панели "Добавить виджет". */
    public enum Group { TIPS, SALES, TRENDS, TASKS, PRODUCT, DEMAND, OTHER }

    /** Кому виджет доступен. */
    public enum Access {
        /** Любой внутренний пользователь. */
        ANY,
        /** Участник CRM (SALES, HEAD, PRODUCT): данные ограничены его сделками или сделками команды. */
        CRM,
        /** Тот, кто видит всю команду CRM (руководитель, продакт). */
        CRM_LEAD,
        /** Качество базы знаний: продакт по своим SKU, руководитель и администратор по всем. */
        CATALOG,
        /** Сводки по всем продактам: руководитель и администратор. */
        CATALOG_ALL,
        /** Владелец SKU. */
        OWNER,
        /** Подсказки: есть правила для продаж и для продукта, остальным показывать нечего. */
        TIPS
    }

    public record Def(String id, Group group, Size size, Access access) {
    }

    /** Виджет на сетке пользователя. */
    public record Placed(Def def, Size size) {
    }

    private static final List<Def> ALL = List.of(
            new Def("tips", Group.TIPS, Size.M, Access.TIPS),
            // продажи
            new Def("deals-open", Group.SALES, Size.S, Access.CRM),
            new Def("deal-tasks-overdue", Group.SALES, Size.S, Access.CRM),
            new Def("deals-no-next", Group.SALES, Size.S, Access.CRM),
            new Def("deals-stalled", Group.SALES, Size.S, Access.CRM),
            new Def("deal-tasks-week", Group.SALES, Size.M, Access.CRM),
            new Def("deals-funnel", Group.SALES, Size.L, Access.CRM),
            new Def("deals-flagged", Group.SALES, Size.M, Access.CRM),
            new Def("deals-resume", Group.SALES, Size.S, Access.CRM),
            new Def("deals-registration", Group.SALES, Size.S, Access.CRM),
            new Def("deals-proposals", Group.SALES, Size.M, Access.CRM),
            new Def("plan-fact", Group.SALES, Size.S, Access.CRM),
            new Def("plan-by-seller", Group.SALES, Size.L, Access.CRM_LEAD),
            new Def("team-summary", Group.SALES, Size.L, Access.CRM_LEAD),
            // динамика за выбранный период
            new Def("trend-summary", Group.TRENDS, Size.L, Access.CRM),
            new Def("trend-new", Group.TRENDS, Size.S, Access.CRM),
            new Def("trend-moves", Group.TRENDS, Size.M, Access.CRM),
            new Def("trend-won", Group.TRENDS, Size.S, Access.CRM),
            new Def("deal-overdue-by-person", Group.SALES, Size.M, Access.CRM_LEAD),
            // продукт
            new Def("artifacts-stale", Group.PRODUCT, Size.S, Access.CATALOG),
            new Def("skus-stale", Group.PRODUCT, Size.S, Access.CATALOG),
            new Def("completeness", Group.PRODUCT, Size.S, Access.CATALOG),
            new Def("questions-open", Group.PRODUCT, Size.S, Access.CATALOG),
            new Def("weakest", Group.PRODUCT, Size.M, Access.CATALOG),
            new Def("review-soon", Group.PRODUCT, Size.S, Access.CATALOG),
            new Def("lifecycle", Group.PRODUCT, Size.M, Access.CATALOG),
            new Def("languages", Group.PRODUCT, Size.S, Access.CATALOG),
            new Def("battlecards-to-me", Group.PRODUCT, Size.S, Access.OWNER),
            new Def("kb-by-owner", Group.PRODUCT, Size.L, Access.CATALOG_ALL),
            // спрос
            new Def("zero-queries", Group.DEMAND, Size.S, Access.CATALOG),
            new Def("top-queries", Group.DEMAND, Size.S, Access.CATALOG),
            new Def("top-skus", Group.DEMAND, Size.S, Access.CATALOG),
            // задачи и прочее
            new Def("my-tasks", Group.TASKS, Size.M, Access.ANY),
            new Def("my-questions", Group.TASKS, Size.S, Access.ANY),
            new Def("my-battlecards", Group.TASKS, Size.S, Access.ANY),
            new Def("notifications", Group.OTHER, Size.S, Access.ANY),
            new Def("quick", Group.OTHER, Size.S, Access.ANY));

    private static final Map<String, Def> BY_ID = index();

    private static final List<String> SALES = List.of("tips", "plan-fact", "deals-open", "deal-tasks-overdue", "deals-no-next", "deals-stalled",
            "deal-tasks-week", "deals-funnel", "deals-flagged", "deals-proposals", "deals-resume", "deals-registration",
            "my-questions", "quick");
    private static final List<String> PRODUCT = List.of("tips", "artifacts-stale", "skus-stale", "completeness", "questions-open",
            "weakest", "my-tasks", "lifecycle", "review-soon", "languages", "battlecards-to-me", "zero-queries", "top-skus");
    private static final List<String> HEAD = List.of("tips", "plan-fact", "trend-summary", "trend-new", "trend-won", "trend-moves", "deals-open",
            "deal-tasks-overdue", "deals-no-next", "deals-stalled", "plan-by-seller", "team-summary", "deals-funnel", "deal-overdue-by-person",
            "kb-by-owner", "zero-queries", "top-skus", "top-queries");
    private static final List<String> ADMIN = List.of("tips", "artifacts-stale", "skus-stale", "completeness", "questions-open",
            "kb-by-owner", "my-tasks", "notifications", "zero-queries", "top-skus");
    /** Сервисный центр, R&D и все, у кого нет своего шаблона. */
    private static final List<String> COMMON = List.of("my-tasks", "my-questions", "notifications", "my-battlecards", "quick");

    private final CrmAccess crm;

    public WidgetCatalog(CrmAccess crm) {
        this.crm = crm;
    }

    private static Map<String, Def> index() {
        Map<String, Def> m = new LinkedHashMap<>();
        ALL.forEach(d -> m.put(d.id(), d));
        return Map.copyOf(m);
    }

    public Optional<Def> find(String id) {
        return Optional.ofNullable(BY_ID.get(id));
    }

    /** Все виджеты, доступные пользователю, в порядке каталога. */
    public List<Def> available(HubUserDetails user) {
        Rights rights = rights(user);
        return ALL.stream().filter(d -> rights.allows(d.access())).toList();
    }

    public boolean allowed(HubUserDetails user, Def def) {
        return rights(user).allows(def.access());
    }

    /** Шаблон по ролям. У человека с несколькими ролями шаблоны объединяются без повторов. */
    public List<Placed> template(HubUserDetails user) {
        Set<Role> roles = user.getRoles();
        List<String> ids = new ArrayList<>();
        if (roles.contains(Role.HEAD)) {
            ids.addAll(HEAD);
        }
        if (roles.contains(Role.SALES)) {
            ids.addAll(SALES);
        }
        if (roles.contains(Role.PRODUCT)) {
            ids.addAll(PRODUCT);
        }
        if (roles.contains(Role.ADMIN)) {
            ids.addAll(ADMIN);
        }
        if (ids.isEmpty()) {
            ids.addAll(COMMON);
        }
        Rights rights = rights(user);
        List<Placed> out = new ArrayList<>();
        for (String id : ids.stream().distinct().toList()) {
            Def d = BY_ID.get(id);
            if (rights.allows(d.access())) {
                out.add(new Placed(d, d.size()));
            }
        }
        return out;
    }

    private Rights rights(HubUserDetails user) {
        Set<Role> roles = user.getRoles();
        boolean internal = roles.stream().anyMatch(r -> r != Role.PARTNER);
        var scope = internal ? crm.find(user) : Optional.<ru.eltex.producthub.crm.domain.CrmData.Scope>empty();
        boolean wide = roles.contains(Role.HEAD) || roles.contains(Role.ADMIN);
        return new Rights(internal, scope.isPresent(), scope.map(s -> s.leading()).orElse(false),
                roles.contains(Role.PRODUCT) || wide, wide, roles.contains(Role.PRODUCT));
    }

    private record Rights(boolean internal, boolean crm, boolean crmLead, boolean catalog, boolean catalogAll, boolean owner) {
        boolean allows(Access a) {
            if (!internal) {
                return false;
            }
            return switch (a) {
                case ANY -> true;
                case CRM -> crm;
                case CRM_LEAD -> crmLead;
                case CATALOG -> catalog;
                case CATALOG_ALL -> catalogAll;
                case OWNER -> owner;
                case TIPS -> crm || catalog;
            };
        }
    }
}
