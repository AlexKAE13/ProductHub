package ru.eltex.producthub.dashboard.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.dashboard.service.LayoutService;
import ru.eltex.producthub.dashboard.service.Period;
import ru.eltex.producthub.dashboard.service.TipService;
import ru.eltex.producthub.dashboard.service.WidgetCatalog.Def;
import ru.eltex.producthub.dashboard.service.WidgetCatalog.Group;
import ru.eltex.producthub.dashboard.service.WidgetCatalog.Placed;
import ru.eltex.producthub.dashboard.service.WidgetService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;
import ru.eltex.producthub.sku.service.ReferenceDataService;

/**
 * Личный дашборд из виджетов. Страница отдает только сетку, каждый виджет догружается отдельно,
 * поэтому медленный виджет не задерживает остальные.
 */
@Controller
public class DashboardController {

    private final LayoutService layouts;
    private final WidgetService widgets;
    private final TipService tips;
    private final ReferenceDataService reference;

    public DashboardController(LayoutService layouts, WidgetService widgets, TipService tips, ReferenceDataService reference) {
        this.layouts = layouts;
        this.widgets = widgets;
        this.tips = tips;
        this.reference = reference;
    }

    @GetMapping("/dashboard")
    public String dashboard(@RequestParam(required = false) Long owner, @RequestParam(required = false) String period,
                            @AuthenticationPrincipal HubUserDetails user, Model ui) {
        List<Placed> placed = layouts.layout(user);
        Map<Group, List<Def>> addable = new LinkedHashMap<>();
        for (Def d : layouts.addable(user, placed)) {
            addable.computeIfAbsent(d.group(), g -> new java.util.ArrayList<>()).add(d);
        }
        boolean canPick = user.getRoles().contains(Role.HEAD) || user.getRoles().contains(Role.ADMIN);
        ui.addAttribute("placed", placed);
        ui.addAttribute("addable", addable);
        ui.addAttribute("customized", layouts.customized(user));
        ui.addAttribute("canPick", canPick);
        ui.addAttribute("owner", canPick ? owner : null);
        ui.addAttribute("owners", canPick ? reference.owners() : List.of());
        ui.addAttribute("scopeNote", scopeNote(user, canPick, owner));
        ui.addAttribute("period", Period.parse(period));
        ui.addAttribute("periods", Period.values());
        ui.addAttribute("activeMenu", "dashboard");
        return "dashboard/index";
    }

    /** Чьи цифры в продуктовых виджетах: подпись под заголовком, чтобы 0 по своим SKU не путали с 0 по всей базе. */
    private static String scopeNote(HubUserDetails user, boolean canPick, Long owner) {
        if (canPick) {
            return owner == null ? "dashboard.scope.note.all" : "dashboard.scope.note.picked";
        }
        return user.getRoles().contains(Role.PRODUCT) ? "dashboard.scope.note.own" : null;
    }

    @GetMapping("/dashboard/widgets/{id}")
    public String widget(@PathVariable String id, @RequestParam(required = false) Long owner,
                         @RequestParam(required = false) String period,
                         @AuthenticationPrincipal HubUserDetails user, Model ui) {
        ui.addAttribute("w", widgets.render(id, user, owner, Period.parse(period)).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        return "dashboard/widget :: widgetBody";
    }

    /** Сохранить раскладку: "id:S,id:M". Отвечает 204, страница уже показывает новое состояние. */
    @PostMapping("/dashboard/layout")
    public ResponseEntity<Void> save(@RequestParam(defaultValue = "") String widgets, @AuthenticationPrincipal HubUserDetails user) {
        if (widgets.length() > 4000) {
            return ResponseEntity.badRequest().build();
        }
        layouts.save(user, widgets);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/dashboard/reset")
    public String reset(@AuthenticationPrincipal HubUserDetails user) {
        layouts.reset(user);
        return "redirect:/dashboard";
    }

    /** Скрыть подсказку на 7 дней. Отвечает пустым фрагментом: подсказка исчезает со страницы. */
    @PostMapping("/dashboard/tips/{key}/hide")
    public ResponseEntity<String> hideTip(@PathVariable String key, @AuthenticationPrincipal HubUserDetails user) {
        if (!tips.hide(user, key)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok("");
    }
}
