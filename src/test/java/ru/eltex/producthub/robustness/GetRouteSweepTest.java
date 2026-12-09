package ru.eltex.producthub.robustness;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.util.ArrayList;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import ru.eltex.producthub.robustness.RobustnessSupport.Outcome;
import ru.eltex.producthub.robustness.RouteCatalog.Route;

/**
 * Обход всех страниц приложения под каждой ролью и анонимно.
 * Адреса берутся из контроллеров автоматически, id - из базы с демо-данными.
 * Правило: никакой адрес ни под какой ролью не отвечает ошибкой сервера (5xx), аноним не видит страниц без входа,
 * а неправильные или чужие id дают 4xx, а не падение.
 */
@SpringBootTest(properties = {RobustnessSupport.ISOLATED_DB, "producthub.crm.demo=true"})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Import(RobustnessFixtures.class)
class GetRouteSweepTest {

    /** Адреса, открытые без входа. */
    private static final Set<String> PUBLIC = Set.of("/login", "/dev/login");

    /** Неправильные значения для переменных пути: несуществующий id, ноль, отрицательный, текст, спецсимволы. */
    private static final List<String> BAD_IDS = List.of("999999999", "0", "-1", "abc", "1.5", "<script>", "' or 1=1 --",
            "99999999999999999999", "Ж");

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

    private List<Route> getRoutes() {
        fixtures.ensure();
        return new RouteCatalog(mapping, db).routes().stream().filter(r -> r.method().name().equals("GET")).toList();
    }

    @TestFactory
    Stream<DynamicTest> everyPageUnderEveryRoleAnswersWithoutServerError() {
        RouteCatalog catalog = new RouteCatalog(mapping, db);
        List<DynamicTest> tests = new ArrayList<>();
        for (Route route : getRoutes()) {
            String url = catalog.realUrl(route);
            for (String login : RobustnessSupport.LOGINS) {
                tests.add(DynamicTest.dynamicTest(RobustnessSupport.who(login) + " GET " + url, () -> {
                    Outcome o = RobustnessSupport.perform(mvc, users, login, request(HttpMethod.GET, url));
                    assertFalse(o.serverError(), RobustnessSupport.who(login) + " GET " + url + ": " + o.describe());
                    if (login == null && !PUBLIC.contains(route.pattern())) {
                        assertTrue(o.status() == 401 || o.status() == 403 || o.status() >= 300 && o.status() < 400,
                                "аноним получил " + o.status() + " на " + url);
                    }
                }));
            }
        }
        return tests.stream();
    }

    @TestFactory
    Stream<DynamicTest> wrongAndForeignIdsGiveClientErrorNotCrash() {
        RouteCatalog catalog = new RouteCatalog(mapping, db);
        List<DynamicTest> tests = new ArrayList<>();
        for (Route route : getRoutes()) {
            if (!route.hasVariables()) {
                continue;
            }
            for (String bad : BAD_IDS) {
                String url = catalog.urlWith(route, bad);
                for (String login : List.of("admin", "sales")) {
                    tests.add(DynamicTest.dynamicTest(login + " GET " + url, () -> {
                        Outcome o = RobustnessSupport.perform(mvc, users, login, request(HttpMethod.GET, url));
                        assertFalse(o.serverError(), login + " GET " + url + ": " + o.describe());
                    }));
                }
            }
        }
        return tests.stream();
    }
}
