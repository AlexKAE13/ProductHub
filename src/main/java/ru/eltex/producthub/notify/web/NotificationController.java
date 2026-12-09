package ru.eltex.producthub.notify.web;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.eltex.producthub.notify.domain.NotificationType;
import ru.eltex.producthub.notify.domain.ObjectRef;
import ru.eltex.producthub.notify.service.NotificationService;
import ru.eltex.producthub.notify.service.SubscriptionService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.web.Toasts;

/** Колокольчик, список уведомлений, настройки по типам и подписки на объекты. */
@Controller
public class NotificationController {

    private final NotificationService notifications;
    private final SubscriptionService subscriptions;

    public NotificationController(NotificationService notifications, SubscriptionService subscriptions) {
        this.notifications = notifications;
        this.subscriptions = subscriptions;
    }

    @GetMapping("/notifications")
    public String list(@AuthenticationPrincipal HubUserDetails user, @RequestParam(defaultValue = "all") String show,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        boolean unreadOnly = "unread".equals(show);
        model.addAttribute("result", notifications.page(user, unreadOnly, page));
        model.addAttribute("show", unreadOnly ? "unread" : "all");
        model.addAttribute("unread", notifications.unreadCount(user));
        return "notifications/index";
    }

    /** Счетчик в колокольчике: страница опрашивает его раз в 30 секунд. */
    @GetMapping("/notifications/badge")
    public String badge() {
        return "notifications/bell :: badge";
    }

    /** Выпадающий список последних уведомлений. */
    @GetMapping("/notifications/panel")
    public String panel(@AuthenticationPrincipal HubUserDetails user, Model model) {
        model.addAttribute("items", notifications.latest(user));
        return "notifications/bell :: panel";
    }

    /** Переход по уведомлению: отмечает прочитанным и ведет к объекту, если он еще доступен. */
    @GetMapping("/notifications/{id}/open")
    public String open(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, RedirectAttributes redirect) {
        return notifications.open(user, id).map(url -> "redirect:" + url).orElseGet(() -> {
            redirect.addFlashAttribute("notifyGone", true);
            return "redirect:/notifications";
        });
    }

    @PostMapping("/notifications/read-all")
    public String readAll(@AuthenticationPrincipal HubUserDetails user,
                          @RequestHeader(value = "HX-Request", required = false) String htmx,
                          HttpServletRequest request, Model model, RedirectAttributes redirect) {
        notifications.markAllRead(user);
        if (htmx != null) {
            Toasts.htmx(request, "notify.allRead");
            model.addAttribute("items", notifications.latest(user));
            return "notifications/bell :: panel";
        }
        Toasts.success(redirect, "notify.allRead");
        return "redirect:/notifications";
    }

    @GetMapping("/notifications/settings")
    public String settings(@AuthenticationPrincipal HubUserDetails user, Model model) {
        Map<NotificationType.Group, List<NotificationService.Preference>> groups = new LinkedHashMap<>();
        for (var p : notifications.preferences(user)) {
            groups.computeIfAbsent(p.type().group(), g -> new ArrayList<>()).add(p);
        }
        model.addAttribute("groups", groups);
        model.addAttribute("subscriptions", subscriptions.mine(user));
        return "notifications/settings";
    }

    @PostMapping("/notifications/settings")
    public String saveSettings(@AuthenticationPrincipal HubUserDetails user,
                               @RequestParam(name = "enabled", required = false) List<String> enabled) {
        Set<NotificationType> types = EnumSet.noneOf(NotificationType.class);
        if (enabled != null) {
            for (String name : enabled) {
                try {
                    types.add(NotificationType.valueOf(name));
                } catch (IllegalArgumentException ignored) {
                    // неизвестный тип пропускаем
                }
            }
        }
        notifications.savePreferences(user, types);
        return "redirect:/notifications/settings";
    }

    /**
     * Подписаться или отписаться. Из HTMX возвращает обновленную кнопку и тост, без JS - переадресует обратно
     * (на карточку объекта или в настройки).
     */
    @PostMapping("/notifications/subscriptions/{type}/{id}")
    public String subscribe(@AuthenticationPrincipal HubUserDetails user, @PathVariable String type, @PathVariable long id,
                            @RequestParam boolean subscribe, @RequestParam(required = false) String back,
                            @RequestHeader(value = "HX-Request", required = false) String htmx,
                            HttpServletRequest request, Model model, RedirectAttributes redirect) {
        boolean now = subscriptions.set(user, ObjectRef.of(type, id), subscribe);
        String message = now ? "notify.subscribed" : "notify.unsubscribed";
        if (htmx != null) {
            Toasts.htmx(request, message);
            model.addAttribute("objectType", type);
            model.addAttribute("objectId", id);
            model.addAttribute("subscribedNow", now);
            return "notifications/follow :: button(objectType=${objectType},objectId=${objectId})";
        }
        Toasts.success(redirect, message);
        return "redirect:" + ("settings".equals(back) ? "/notifications/settings"
                : subscriptions.urlOf(ObjectRef.of(type, id)));
    }
}
