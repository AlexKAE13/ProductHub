package ru.eltex.producthub.settings;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import ru.eltex.producthub.importer.SeedImportService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.HubUserDetailsService;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
class SettingsTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    UserSettingsService service;
    @Autowired
    HubUserDetailsService users;
    @Autowired
    SeedImportService importer;
    @Autowired
    JdbcTemplate jdbc;

    HubUserDetails sales;
    HubUserDetails product;

    @BeforeEach
    void setUp() {
        importer.execute("test");
        sales = users.loadUserByUsername("sales");
        product = users.loadUserByUsername("product");
        service.save(sales.getId(), UserSettingsView.DEFAULTS);
        service.save(product.getId(), UserSettingsView.DEFAULTS);
    }

    @Test
    void defaultsAreSideMenuNormalDensity() {
        UserSettingsView v = service.get(users.loadUserByUsername("head").getId());
        assertEquals(MenuLayout.SIDE, v.menuLayout());
        assertEquals(Density.NORMAL, v.density());
        assertEquals(StartPage.HOME, v.startPage());
        assertFalse(v.sidebarCollapsed());
        assertEquals("layout-side theme-modern", v.bodyClasses());
    }

    @Test
    void settingsAreSavedPerUser() {
        service.save(sales.getId(), new UserSettingsView(MenuLayout.SIDE, true, Density.COMPACT, StartPage.CATALOG, false, true));
        UserSettingsView mine = service.get(sales.getId());
        assertEquals(MenuLayout.SIDE, mine.menuLayout());
        assertTrue(mine.sidebarCollapsed());
        assertEquals("layout-side sidebar-collapsed density-compact theme-modern", mine.bodyClasses());
        assertEquals(MenuLayout.SIDE, service.get(product.getId()).menuLayout(), "чужие настройки не меняются");
    }

    @Test
    void activeSidebarIsSavedAndCollapsesBody() {
        UserSettingsView d = UserSettingsView.DEFAULTS;
        service.save(sales.getId(), new UserSettingsView(d.menuLayout(), false, d.density(), d.startPage(), false, false,
                d.look(), true));
        UserSettingsView mine = service.get(sales.getId());
        assertTrue(mine.sidebarActive());
        assertEquals("layout-side sidebar-collapsed sidebar-active theme-modern", mine.bodyClasses());
        assertFalse(service.get(product.getId()).sidebarActive());
    }

    @Test
    void glassIsNormalizedAndMapsToOpacity() {
        Look l = new Look(UiTheme.MODERN, ColorMode.LIGHT, Palette.PINE, Background.MESH, "dunes", null, 18, 0, 500).sanitized();
        assertEquals(85, l.glass(), "прозрачность не больше 85 %");
        assertEquals(0.23, l.glassOpacity(), 0.001);
        // старое сохраненное значение 100 % тоже ограничивается
        assertEquals(0.23, new Look(UiTheme.MODERN, ColorMode.LIGHT, Palette.PINE, Background.MESH, "dunes", null, 18, 0, 100)
                .glassOpacity(), 0.001);
        assertEquals(0.95, new Look(UiTheme.MODERN, ColorMode.LIGHT, Palette.PINE, Background.MESH, "dunes", null, 18, 0, -3)
                .sanitized().glassOpacity(), 0.001);
    }

    @Test
    @WithUserDetails("sales")
    void settingsPageShowsRenamedPaletteAndActiveSidebar() throws Exception {
        mvc.perform(get("/settings")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Бор")))
                .andExpect(content().string(not(containsString("Хвоя"))))
                .andExpect(content().string(containsString("Активный сайдбар")))
                .andExpect(content().string(containsString("name=\"glass\"")));
    }

    @Test
    @WithUserDetails("sales")
    void settingsPageOpensForAnyInternalUser() throws Exception {
        mvc.perform(get("/settings")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Меню")))
                .andExpect(content().string(containsString("Плотность таблиц")))
                .andExpect(content().string(containsString("После входа открывать")));
    }

    @Test
    @WithUserDetails("partner")
    void partnerHasNoSettingsPage() throws Exception {
        mvc.perform(get("/settings")).andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails("sales")
    void sideMenuByDefault() throws Exception {
        mvc.perform(get("/catalog"))
                .andExpect(content().string(containsString("layout-side")))
                .andExpect(content().string(containsString("class=\"sidebar\"")));
    }

    @Test
    @WithUserDetails("sales")
    void topMenuWhenChosenHasNoSidebar() throws Exception {
        service.save(sales.getId(), new UserSettingsView(MenuLayout.TOP, false, Density.NORMAL, StartPage.HOME, false, false));
        mvc.perform(get("/catalog"))
                .andExpect(content().string(containsString("layout-top")))
                .andExpect(content().string(containsString("class=\"topbar\"")))
                .andExpect(content().string(not(containsString("class=\"sidebar\""))))
                .andExpect(content().string(not(containsString("sidebarToggle"))));
    }

    @Test
    @WithUserDetails("sales")
    void savingSideLayoutSwitchesPagesToSidebarWithToggle() throws Exception {
        mvc.perform(post("/settings").with(csrf()).param("menuLayout", "SIDE").param("density", "COMPACT")
                        .param("startPage", "CATALOG"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/catalog"))
                .andExpect(content().string(containsString("layout-side density-compact")))
                .andExpect(content().string(containsString("class=\"sidebar\"")))
                .andExpect(content().string(containsString("sidebarToggle")))
                .andExpect(content().string(not(containsString("class=\"topbar\""))))
                .andExpect(content().string(containsString("Настройки")));
        // меню показывается один раз, а не дублируется определением фрагмента
        String html = mvc.perform(get("/catalog")).andReturn().getResponse().getContentAsString();
        assertEquals(1, html.split("class=\"menu\"", -1).length - 1, "меню на странице одно");
    }

    @Test
    @WithUserDetails("sales")
    void collapsingSidebarIsRemembered() throws Exception {
        service.save(sales.getId(), new UserSettingsView(MenuLayout.SIDE, false, Density.NORMAL, StartPage.HOME, false, false));
        mvc.perform(post("/settings/sidebar").with(csrf()).param("collapsed", "true")).andExpect(status().isNoContent());
        mvc.perform(get("/catalog")).andExpect(content().string(containsString("layout-side sidebar-collapsed")));
        mvc.perform(post("/settings/sidebar").with(csrf()).param("collapsed", "false")).andExpect(status().isNoContent());
        mvc.perform(get("/catalog")).andExpect(content().string(not(containsString("sidebar-collapsed\""))));
    }

    @Test
    @WithUserDetails("sales")
    void menuItemsStillFollowRolesInSidebar() throws Exception {
        service.save(sales.getId(), new UserSettingsView(MenuLayout.SIDE, false, Density.NORMAL, StartPage.HOME, false, false));
        mvc.perform(get("/catalog"))
                .andExpect(content().string(containsString("Каталог")))
                .andExpect(content().string(not(containsString("Справочники"))))
                .andExpect(content().string(containsString("Дашборд")));
    }

    @Test
    void startPageIsOpenedAfterSwitchingUser() throws Exception {
        service.save(sales.getId(), new UserSettingsView(MenuLayout.TOP, false, Density.NORMAL, StartPage.CATALOG, false, false));
        mvc.perform(post("/dev/login-as").param("login", "sales").with(csrf()).session(new MockHttpSession()))
                .andExpect(redirectedUrl("/catalog"));
        mvc.perform(post("/dev/login-as").param("login", "head").with(csrf()).session(new MockHttpSession()))
                .andExpect(redirectedUrl("/"));
    }

    @Test
    @WithUserDetails("product")
    void catalogDefaultsFollowPersonalSettings() throws Exception {
        // без настроек: все SKU, EOL скрыты
        mvc.perform(get("/catalog")).andExpect(content().string(not(containsString("Найдено: 0"))));
        service.save(product.getId(), new UserSettingsView(MenuLayout.TOP, false, Density.NORMAL, StartPage.HOME, true, true));
        // только мои + EOL: владелец по умолчанию - тест-продакт. В сиде у него SKU нет, но другие тесты создают
        // SKU от его имени в общей базе, поэтому ожидаемое число берем из базы
        long own = jdbc.queryForObject("select count(*) from sku s where s.deleted = false and exists"
                + " (select 1 from sku_owner so where so.sku_id = s.id and so.user_id = ?)", Long.class, product.getId());
        long all = jdbc.queryForObject("select count(*) from sku where deleted = false", Long.class);
        assertTrue(own < all);
        mvc.perform(get("/catalog")).andExpect(content().string(containsString("Найдено: " + own + "<")));
        // явные параметры в адресе важнее настроек
        mvc.perform(get("/catalog?owner=")).andExpect(content().string(not(containsString("Найдено: " + own + "<"))));
    }
}
