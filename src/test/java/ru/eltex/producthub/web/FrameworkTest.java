package ru.eltex.producthub.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import ru.eltex.producthub.security.Role;
import ru.eltex.producthub.security.UserRepository;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
class FrameworkTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    UserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    /** 7 тестовых, 2 владельца SKU, 7 коллег (миграция V13). */
    static final List<String> SEED_LOGINS = List.of("admin", "head", "product", "sales", "service", "rnd", "partner",
            "kuznetsov", "smith", "golovanov", "litosh", "maslov", "moiseev", "nagornova", "osokin", "polukhin");

    @Test
    void seedUsersCoverAllRoles() {
        // База тестов общая для всех классов: другие тесты добавляют своих пользователей (LDAP, демо CRM),
        // поэтому проверяем учетные записи из миграций, а не общее число строк.
        List<String> seeded = jdbc.queryForList("select login from app_user where login in ("
                + String.join(",", Collections.nCopies(SEED_LOGINS.size(), "?")) + ")", String.class, SEED_LOGINS.toArray());
        assertEquals(Set.copyOf(SEED_LOGINS), Set.copyOf(seeded));
        Set<String> roles = Set.copyOf(jdbc.queryForList("select distinct r.role from app_user_role r join app_user u on u.id = r.user_id"
                + " where u.login in (" + String.join(",", Collections.nCopies(SEED_LOGINS.size(), "?")) + ")", String.class, SEED_LOGINS.toArray()));
        for (Role role : Role.values()) {
            assertTrue(roles.contains(role.name()), "нет пользователя с ролью " + role);
        }
    }

    @Test
    void anonymousIsSentToDevLogin() throws Exception {
        mvc.perform(get("/")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/dev/login"));
    }

    @Test
    void devLoginPageIsOpenAndListsUsers() throws Exception {
        mvc.perform(get("/dev/login")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Тест Продакт-менеджер")));
    }

    @Test
    @WithUserDetails("sales")
    void salesSeesBasicMenuOnly() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Каталог")))
                .andExpect(content().string(containsString("Рабочие задачи")))
                .andExpect(content().string(containsString("Дашборд")))
                .andExpect(content().string(not(containsString("Справочники"))));
    }

    @Test
    @WithUserDetails("head")
    void headSeesDashboardButNotDirectories() throws Exception {
        mvc.perform(get("/"))
                .andExpect(content().string(containsString("Дашборд")))
                .andExpect(content().string(not(containsString("Справочники"))));
        mvc.perform(get("/dashboard")).andExpect(status().isOk());
        mvc.perform(get("/directories")).andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails("product")
    void productSeesDirectoriesAndDashboard() throws Exception {
        mvc.perform(get("/"))
                .andExpect(content().string(containsString("Дашборд")))
                .andExpect(content().string(containsString("Справочники")));
        mvc.perform(get("/directories")).andExpect(status().isOk());
    }

    @Test
    @WithUserDetails("admin")
    void adminSeesEverything() throws Exception {
        mvc.perform(get("/"))
                .andExpect(content().string(containsString("Дашборд")))
                .andExpect(content().string(containsString("Справочники")));
        mvc.perform(get("/dashboard")).andExpect(status().isOk());
        mvc.perform(get("/directories")).andExpect(status().isOk());
    }

    @Test
    @WithUserDetails("sales")
    void salesCannotOpenRestrictedSections() throws Exception {
        mvc.perform(get("/directories")).andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails("partner")
    void partnerHasNoAccessToInternalPages() throws Exception {
        mvc.perform(get("/")).andExpect(status().isForbidden());
        mvc.perform(get("/catalog")).andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails("admin")
    void responseHasServerTimingHeaderAndFooterTime() throws Exception {
        mvc.perform(get("/catalog"))
                .andExpect(status().isOk())
                .andExpect(header().string("Server-Timing", containsString("app;dur=")))
                .andExpect(content().string(containsString("Время ответа:")));
    }

    @Test
    @WithUserDetails("sales")
    void footerTimeHiddenForOrdinaryRoleButServerTimingKept() throws Exception {
        mvc.perform(get("/catalog"))
                .andExpect(status().isOk())
                .andExpect(header().string("Server-Timing", containsString("app;dur=")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Время ответа:"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("профиль dev"))));
    }

    @Test
    @WithUserDetails("head")
    void footerTimeHiddenForHead() throws Exception {
        mvc.perform(get("/catalog")).andExpect(content().string(org.hamcrest.Matchers.not(containsString("Время ответа:"))));
    }

    @Test
    @WithUserDetails("sales")
    void homeShowsHumanRoleNames() throws Exception {
        mvc.perform(get("/"))
                .andExpect(content().string(containsString("Менеджер по продажам")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Ваши роли: SALES"))));
    }

    @Test
    @WithUserDetails("product")
    void directoriesTechnicalHintsHiddenForProduct() throws Exception {
        mvc.perform(get("/directories"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("application.yml"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Regexp"))));
    }

    @Test
    @WithUserDetails("admin")
    void directoriesTechnicalHintsVisibleForAdmin() throws Exception {
        mvc.perform(get("/directories"))
                .andExpect(content().string(containsString("application.yml")))
                .andExpect(content().string(containsString("Regexp")));
    }

    @Test
    @WithUserDetails("sales")
    void settingsHasNoEmptyHiddenFeaturesCard() throws Exception {
        mvc.perform(get("/settings"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("hiddenFeaturesInfo"))));
    }

    @Test
    void switchingUserChangesAccess() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/dev/login-as").param("login", "sales").with(csrf()).session(session))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/directories").session(session)).andExpect(status().isForbidden());

        mvc.perform(post("/dev/login-as").param("login", "admin").with(csrf()).session(session))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/directories").session(session)).andExpect(status().isOk());
    }

    @Test
    void loginAsRequiresCsrfToken() throws Exception {
        mvc.perform(post("/dev/login-as").param("login", "admin")).andExpect(status().isForbidden());
    }
}
