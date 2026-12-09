package ru.eltex.producthub.web;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.MessageSource;
import org.springframework.web.servlet.FlashMap;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.support.RequestContextUtils;
import org.springframework.web.servlet.view.RedirectView;

/**
 * Единые тосты об успешных действиях. После POST-формы, которая закончилась переадресацией без ошибок, кладет во
 * флеш-атрибут ключ сообщения по последнему сегменту адреса: .../delete - "Удалено", .../archive - "Перенесено
 * в архив", создание - "Создано", остальное - "Сохранено". Ошибки форм не трогает: если среди флеш-атрибутов
 * есть что-то про ошибку, тост не показывается, а сообщение об ошибке выводится как раньше.
 */
public class ToastInterceptor implements HandlerInterceptor {

    private static final Set<String> SKIP_PATHS = Set.of("/login", "/logout", "/dev/login-as");
    /** Флеш-атрибуты, которые уже выводят свое сообщение об успехе на странице: дубль тоста не нужен. */
    private static final Set<String> INLINE_SUCCESS = Set.of("saved", "message", "cardSaved", "reindexed", "staleArtifacts",
            "reviewSkus", "tagDeleted", "token", "lastRun");
    private static final Map<String, String> BY_SEGMENT = Map.ofEntries(
            Map.entry("delete", "toast.deleted"), Map.entry("remove", "toast.deleted"),
            Map.entry("archive", "toast.archived"), Map.entry("archive-page", "toast.archived"),
            Map.entry("unarchive", "toast.restored"), Map.entry("unarchive-page", "toast.restored"),
            Map.entry("chat", "toast.sent"), Map.entry("comments", "toast.sent"), Map.entry("questions", "toast.sent"),
            Map.entry("answer", "toast.sent"), Map.entry("battlecard-requests", "toast.sent"),
            Map.entry("upload", "toast.uploaded"), Map.entry("attachments", "toast.uploaded"), Map.entry("versions", "toast.uploaded"),
            Map.entry("publish", "toast.published"),
            Map.entry("tasks", "toast.created"), Map.entry("boards", "toast.created"), Map.entry("companies", "toast.created"),
            Map.entry("deals", "toast.created"), Map.entry("cases", "toast.created"), Map.entry("firmware", "toast.created"),
            Map.entry("artifacts", "toast.created"), Map.entry("skus", "toast.created"),
            Map.entry("legal", "toast.added"), Map.entry("sites", "toast.added"), Map.entry("contacts", "toast.added"),
            Map.entry("members", "toast.added"), Map.entry("team", "toast.added"), Map.entry("parties", "toast.added"),
            Map.entry("proposals", "toast.added"), Map.entry("events", "toast.added"), Map.entry("tags", "toast.added"),
            Map.entry("complete", "toast.done"), Map.entry("done", "toast.done"), Map.entry("close", "toast.closed"));

    private final MessageSource messages;

    public ToastInterceptor(MessageSource messages) {
        this.messages = messages;
    }

    @Override
    public void postHandle(HttpServletRequest request, HttpServletResponse response, Object handler, ModelAndView mav) {
        Object htmx = request.getAttribute(Toasts.HTMX);
        if (htmx instanceof String key && !response.isCommitted()) {
            String text = messages.getMessage(key, null, key, Locale.forLanguageTag("ru"));
            response.setHeader("HX-Trigger", "{\"hub-toast\":{\"text\":\"" + asciiJson(text) + "\"}}");
            return;
        }
        if (!"POST".equals(request.getMethod()) || mav == null || !isRedirect(mav) || response.getStatus() >= 400) {
            return;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (SKIP_PATHS.contains(path) || request.getHeader("HX-Request") != null) {
            return;
        }
        FlashMap flash = RequestContextUtils.getOutputFlashMap(request);
        if (flash == null || flash.containsKey(Toasts.FLASH) || flash.remove(Toasts.NONE) != null) {
            return;
        }
        for (String name : flash.keySet()) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.contains("error") || lower.contains("conflict") || lower.contains("expired")
                    || INLINE_SUCCESS.contains(name)) {
                return;
            }
        }
        flash.put(Toasts.FLASH, keyFor(path));
    }

    static String keyFor(String path) {
        List<String> segments = List.of(path.replaceAll("/+$", "").split("/"));
        String last = segments.isEmpty() ? "" : segments.getLast();
        return BY_SEGMENT.getOrDefault(last, "toast.saved");
    }

    private static boolean isRedirect(ModelAndView mav) {
        return mav.getView() instanceof RedirectView || (mav.getViewName() != null && mav.getViewName().startsWith("redirect:"));
    }

    /** JSON-строка только из ASCII: заголовки HTTP не должны содержать кириллицу. */
    static String asciiJson(String text) {
        StringBuilder sb = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') {
                sb.append('\\').append(c);
            } else if (c < 0x20 || c > 0x7e) {
                sb.append(String.format("\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
