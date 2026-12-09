package ru.eltex.producthub.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.FlashMap;
import org.springframework.web.servlet.ModelAndView;

class ToastInterceptorTest {

    private final ToastInterceptor interceptor = new ToastInterceptor(new StaticMessageSource());

    private static MockHttpServletRequest post(String uri, FlashMap flash) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setAttribute(DispatcherServlet.OUTPUT_FLASH_MAP_ATTRIBUTE, flash);
        return request;
    }

    @Test
    void picksMessageByLastPathSegment() {
        assertEquals("toast.deleted", ToastInterceptor.keyFor("/artifacts/5/delete"));
        assertEquals("toast.archived", ToastInterceptor.keyFor("/tasks/5/archive"));
        assertEquals("toast.created", ToastInterceptor.keyFor("/crm/deals"));
        assertEquals("toast.added", ToastInterceptor.keyFor("/crm/companies/3/contacts"));
        assertEquals("toast.saved", ToastInterceptor.keyFor("/crm/deals/3/edit"));
        assertEquals("toast.saved", ToastInterceptor.keyFor("/settings/"));
    }

    @Test
    void addsToastOnlyAfterSuccessfulRedirect() {
        FlashMap ok = new FlashMap();
        interceptor.postHandle(post("/crm/deals/1/edit", ok), new MockHttpServletResponse(), null, new ModelAndView("redirect:/crm/deals/1"));
        assertEquals("toast.saved", ok.get(Toasts.FLASH));

        FlashMap failed = new FlashMap();
        failed.put("error", "crm.error.fields");
        interceptor.postHandle(post("/crm/deals/1/events", failed), new MockHttpServletResponse(), null, new ModelAndView("redirect:/crm/deals/1"));
        assertNull(failed.get(Toasts.FLASH), "ошибка формы остается ошибкой");

        FlashMap form = new FlashMap();
        interceptor.postHandle(post("/tasks", form), new MockHttpServletResponse(), null, new ModelAndView("tasks/new"));
        assertNull(form.get(Toasts.FLASH), "форма с ошибками показана заново, без переадресации");

        FlashMap inline = new FlashMap();
        inline.put("saved", true);
        interceptor.postHandle(post("/settings", inline), new MockHttpServletResponse(), null, new ModelAndView("redirect:/settings"));
        assertNull(inline.get(Toasts.FLASH), "на странице уже есть свое сообщение");

        FlashMap login = new FlashMap();
        interceptor.postHandle(post("/dev/login-as", login), new MockHttpServletResponse(), null, new ModelAndView("redirect:/"));
        assertNull(login.get(Toasts.FLASH));

        FlashMap off = new FlashMap();
        off.put(Toasts.NONE, true);
        interceptor.postHandle(post("/tasks/1/move", off), new MockHttpServletResponse(), null, new ModelAndView("redirect:/tasks"));
        assertNull(off.get(Toasts.FLASH));
    }

    @Test
    void htmxToastGoesToAsciiHeader() {
        StaticMessageSource messages = new StaticMessageSource();
        messages.addMessage("notify.subscribed", java.util.Locale.forLanguageTag("ru"), "Вы подписались \"сразу\"");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/x");
        Toasts.htmx(request, "notify.subscribed");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new ToastInterceptor(messages).postHandle(request, response, null, new ModelAndView("x :: y"));
        String header = response.getHeader("HX-Trigger");
        assertEquals(header.chars().allMatch(c -> c < 0x80), true);
        assertEquals("{\"hub-toast\":{\"text\":\"\\u0412\\u044b \\u043f\\u043e\\u0434\\u043f\\u0438\\u0441\\u0430\\u043b\\u0438\\u0441\\u044c \\\"\\u0441\\u0440\\u0430\\u0437\\u0443\\\"\"}}", header);
    }
}
