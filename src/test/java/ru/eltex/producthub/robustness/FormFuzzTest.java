package ru.eltex.producthub.robustness;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.beans.Introspector;
import java.beans.PropertyDescriptor;
import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import ru.eltex.producthub.robustness.RobustnessSupport.Outcome;
import ru.eltex.producthub.robustness.RouteCatalog.Route;

/**
 * Неправильные действия пользователя на каждой форме и каждом действии (POST, PUT, PATCH, DELETE):
 * пустые поля, пробелы, очень длинный текст, спецсимволы и кириллица, строки, похожие на XSS и SQL-инъекцию,
 * числа вне диапазона, файлы со странными именами. Под администратором, продажником и партнером.
 * Правило: приложение отвечает отказом или сохраняет, но не падает с ошибкой сервера,
 * и нигде потом не показывает введенный скрипт как исполняемый HTML.
 */
@SpringBootTest(properties = {RobustnessSupport.FUZZ_DB, "producthub.crm.demo=true"})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Import(RobustnessFixtures.class)
class FormFuzzTest {

    static final String XSS = "<script>alert('xss-probe')</script><img src=x onerror=alert(1)>";

    /** Значения, которые подставляются во все поля формы сразу. */
    static final List<String> NASTY = List.of(
            "",
            "   ",
            "я".repeat(5000),
            XSS,
            "' OR 1=1; DROP TABLE sku; --",
            "Ёлка «кавычки» \"двойные\" \\ / & % _ ; \u0000 \t",
            "😀🚀 emoji",
            "-1",
            "99999999999999999999",
            "2026-13-45");

    /** Действия, которые запускают тяжелые фоновые работы или меняют входящего пользователя. */
    private static final Set<String> SKIP = Set.of("/dev/login-as", "/directories/import", "/directories/reindex",
            "/directories/daily-checks", "/artifacts/import/scan");

    private static final List<String> ACTORS = List.of("admin", "sales", "partner");

    @Autowired
    MockMvc mvc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Autowired
    JdbcTemplate db;

    @Autowired
    UserDetailsService users;

    @Autowired
    RobustnessFixtures fixtures;

    @TestFactory
    Stream<DynamicTest> nastyInputOnEveryActionNeverCrashes() {
        fixtures.ensure();
        RouteCatalog catalog = new RouteCatalog(mapping, db);
        List<Route> actions = catalog.routes().stream()
                .filter(r -> !r.method().name().equals("GET") && !SKIP.contains(r.pattern())).toList();
        List<DynamicTest> tests = new ArrayList<>();
        for (Route route : actions) {
            for (String login : ACTORS) {
                for (int i = 0; i < NASTY.size(); i++) {
                    String value = NASTY.get(i);
                    String label = login + " " + route + " #" + i + " " + preview(value);
                    tests.add(DynamicTest.dynamicTest(label, () -> {
                        String url = catalog.realUrl(route);
                        Outcome o = RobustnessSupport.perform(mvc, users, login, build(route, url, value));
                        assertFalse(o.serverError(), label + " -> " + url + ": " + o.describe());
                    }));
                }
            }
        }
        // После всех попыток: введенный скрипт нигде не выводится как HTML
        for (Route route : catalog.routes()) {
            if (!route.method().name().equals("GET")) {
                continue;
            }
            tests.add(DynamicTest.dynamicTest("нет XSS: admin GET " + route.pattern(), () -> {
                String url = catalog.realUrl(route);
                Outcome o = RobustnessSupport.perform(mvc, users, "admin", request(HttpMethod.GET, url));
                assertFalse(o.body().contains("<script>alert('xss-probe')"), "скрипт выведен без экранирования на " + url);
                assertFalse(o.body().contains("<img src=x onerror"), "тег img выведен без экранирования на " + url);
            }));
        }
        return tests.stream();
    }

    private AbstractMockHttpServletRequestBuilder<?> build(Route route, String url, String value) {
        Set<String> names = new LinkedHashSet<>();
        boolean multipart = false;
        boolean json = false;
        for (Parameter p : route.handler().getMethod().getParameters()) {
            if (p.isAnnotationPresent(PathVariable.class) || p.isAnnotationPresent(AuthenticationPrincipal.class)) {
                continue;
            }
            if (p.isAnnotationPresent(RequestBody.class)) {
                json = true;
                continue;
            }
            if (MultipartFile.class.isAssignableFrom(p.getType()) || p.getParameterizedType().getTypeName().contains("MultipartFile")) {
                multipart = true;
                names.add("multipart:" + requestName(p));
                continue;
            }
            RequestParam rp = p.getAnnotation(RequestParam.class);
            if (rp != null) {
                names.add(requestName(p));
                continue;
            }
            if (isForm(p.getType())) {
                names.addAll(formFields(p.getType()));
            }
        }
        AbstractMockHttpServletRequestBuilder<?> b;
        if (multipart) {
            MockMultipartHttpServletRequestBuilder mb = multipart(HttpMethod.valueOf(route.method().name()), url);
            for (String n : names) {
                if (n.startsWith("multipart:")) {
                    String fileName = value.isBlank() ? "" : value.substring(0, Math.min(value.length(), 200)) + ".pdf";
                    mb.file(new MockMultipartFile(n.substring(10), fileName, "application/pdf",
                            ("%PDF-1.4\n" + value).getBytes(StandardCharsets.UTF_8)));
                }
            }
            b = mb;
        } else {
            b = request(HttpMethod.valueOf(route.method().name()), url);
        }
        if (json) {
            b.contentType(MediaType.APPLICATION_JSON).content(jsonFor(value));
        }
        for (String n : names) {
            if (!n.startsWith("multipart:")) {
                b.param(n, value);
            }
        }
        return b.with(csrf());
    }

    /** Тело JSON: по очереди мусор, пустой объект и объект с подставленным значением. */
    private static String jsonFor(String value) {
        String escaped = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\u0000", "\\u0000").replace("\t", "\\t");
        return switch (Math.abs(value.hashCode()) % 4) {
            case 0 -> "{}";
            case 1 -> "not json at all";
            case 2 -> "[]";
            default -> "{\"name\":\"" + escaped + "\",\"key\":\"" + escaped + "\",\"version\":\"" + escaped + "\",\"graph\":null,"
                    + "\"diagram\":{\"blocks\":[{\"id\":\"" + escaped + "\"}],\"links\":[]}}";
        };
    }

    private static String requestName(Parameter p) {
        RequestParam rp = p.getAnnotation(RequestParam.class);
        if (rp != null && !rp.value().isEmpty()) {
            return rp.value();
        }
        if (rp != null && !rp.name().isEmpty()) {
            return rp.name();
        }
        return p.getName();
    }

    private static boolean isForm(Class<?> type) {
        return type.getPackageName().startsWith("ru.eltex.producthub") && !type.isEnum();
    }

    private static List<String> formFields(Class<?> type) {
        List<String> result = new ArrayList<>();
        if (type.isRecord()) {
            for (RecordComponent c : type.getRecordComponents()) {
                result.add(c.getName());
            }
            return result;
        }
        try {
            for (PropertyDescriptor pd : Introspector.getBeanInfo(type, Object.class).getPropertyDescriptors()) {
                if (pd.getWriteMethod() != null) {
                    result.add(pd.getName());
                }
            }
        } catch (java.beans.IntrospectionException e) {
            throw new IllegalStateException(e);
        }
        return result;
    }

    private static String preview(String value) {
        String v = value.replace("\u0000", "\\0");
        return v.length() > 20 ? v.substring(0, 20) + "...(" + v.length() + ")" : "[" + v + "]";
    }
}
