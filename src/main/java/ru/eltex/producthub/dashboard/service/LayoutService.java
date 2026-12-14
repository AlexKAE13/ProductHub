package ru.eltex.producthub.dashboard.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.dashboard.repo.DashboardLayoutRepository;
import ru.eltex.producthub.dashboard.service.WidgetCatalog.Def;
import ru.eltex.producthub.dashboard.service.WidgetCatalog.Placed;
import ru.eltex.producthub.dashboard.service.WidgetCatalog.Size;
import ru.eltex.producthub.security.HubUserDetails;

/**
 * Раскладка дашборда: хранится у пользователя на сервере, без нее показывается шаблон роли.
 * Виджеты, на которые у пользователя больше нет прав (сменилась группа LDAP), из раскладки молча выпадают.
 */
@Service
public class LayoutService {

    static final int MAX_WIDGETS = 40;

    private final DashboardLayoutRepository repo;
    private final WidgetCatalog catalog;

    public LayoutService(DashboardLayoutRepository repo, WidgetCatalog catalog) {
        this.repo = repo;
        this.catalog = catalog;
    }

    @Transactional(readOnly = true)
    public List<Placed> layout(HubUserDetails user) {
        return repo.layout(user.getId()).map(raw -> parse(user, raw)).orElseGet(() -> catalog.template(user));
    }

    public boolean customized(HubUserDetails user) {
        return repo.layout(user.getId()).isPresent();
    }

    /** Доступные виджеты, которых сейчас нет на сетке, для панели "Добавить виджет". */
    public List<Def> addable(HubUserDetails user, List<Placed> placed) {
        Set<String> on = placed.stream().map(p -> p.def().id()).collect(Collectors.toSet());
        return catalog.available(user).stream().filter(d -> !on.contains(d.id())).toList();
    }

    /** Сохранить раскладку из строки "id:S,id:M". Неизвестные и недоступные виджеты отбрасываются. */
    @Transactional
    public List<Placed> save(HubUserDetails user, String raw) {
        List<Placed> placed = parse(user, raw == null ? "" : raw);
        repo.save(user.getId(), format(placed));
        return placed;
    }

    @Transactional
    public void reset(HubUserDetails user) {
        repo.reset(user.getId());
    }

    List<Placed> parse(HubUserDetails user, String raw) {
        List<Placed> out = new ArrayList<>();
        Set<String> allowed = catalog.available(user).stream().map(Def::id).collect(Collectors.toSet());
        Set<String> seen = new HashSet<>();
        for (String part : raw.split(",")) {
            String[] pair = part.trim().split(":", 2);
            String id = pair[0].trim();
            if (id.isEmpty() || !seen.add(id) || out.size() >= MAX_WIDGETS) {
                continue;
            }
            catalog.find(id).filter(d -> allowed.contains(d.id()))
                    .ifPresent(d -> out.add(new Placed(d, size(pair.length > 1 ? pair[1] : null, d.size()))));
        }
        return out;
    }

    private static Size size(String value, Size fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Size.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    static String format(List<Placed> placed) {
        return placed.stream().map(p -> p.def().id() + ":" + p.size()).collect(Collectors.joining(","));
    }
}
