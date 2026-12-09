package ru.eltex.producthub.web;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Всплывающие сообщения об успешном действии (тосты). Обычно ничего вызывать не нужно: {@link ToastInterceptor}
 * сам показывает тост после успешной отправки формы с переадресацией ("Сохранено", "Удалено" и т.п.).
 * Методы ниже нужны, чтобы задать свой текст, отказаться от тоста или показать его в ответ на HTMX-запрос.
 */
public final class Toasts {

    /** Ключ флеш-атрибута с ключом сообщения из messages_ru.properties. */
    public static final String FLASH = "toast";
    /** Флеш-атрибут: тост для этой переадресации не нужен. */
    static final String NONE = "toastNone";
    /** Атрибут запроса: тост для HTMX-ответа (заголовок HX-Trigger). */
    static final String HTMX = Toasts.class.getName() + ".htmx";

    private Toasts() {
    }

    /** Свой текст тоста после переадресации. */
    public static void success(RedirectAttributes redirect, String messageKey) {
        redirect.addFlashAttribute(FLASH, messageKey);
    }

    /** Не показывать тост (например, на странице уже есть подробное сообщение). */
    public static void none(RedirectAttributes redirect) {
        redirect.addFlashAttribute(NONE, true);
    }

    /** Тост в ответ на HTMX-запрос: страница не перезагружается, сообщение придет в заголовке HX-Trigger. */
    public static void htmx(HttpServletRequest request, String messageKey) {
        request.setAttribute(HTMX, messageKey);
    }
}
