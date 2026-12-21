package ru.eltex.producthub.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.repo.DealRepository;
import ru.eltex.producthub.crm.service.DealService;
import ru.eltex.producthub.dashboard.service.WidgetCatalog;
import ru.eltex.producthub.dashboard.service.WidgetCatalog.Def;
import ru.eltex.producthub.dashboard.service.WidgetCatalog.Placed;
import ru.eltex.producthub.security.HubUserDetails;

/** Дашборд из виджетов: доступ всем ролям, шаблоны, права каждого виджета, раскладка, подсказки. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:crm-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class DashboardWidgetsTest {

    private static final List<String> INTERNAL = List.of("product", "service", "sales", "rnd", "head", "admin");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate db;
    @Autowired
    WidgetCatalog catalog;
    @Autowired
    UserDetailsService users;
    @Autowired
    DealRepository deals;
    @Autowired
    DealService dealService;

    private HubUserDetails user(String login) {
        return (HubUserDetails) users.loadUserByUsername(login);
    }

    private List<String> template(String login) {
        return catalog.template(user(login)).stream().map(p -> p.def().id()).toList();
    }

    private long id(String login) {
        return db.queryForObject("select id from app_user where login = ?", Long.class, login);
    }

    @Test
    void everyInternalRoleOpensDashboardAndEveryAvailableWidget() throws Exception {
        for (String login : INTERNAL) {
            var u = user(login);
            mvc.perform(get("/dashboard").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(u)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("dash-board")));
            assertThat(catalog.template(u)).as(login).isNotEmpty();
            for (Def d : catalog.available(u)) {
                mvc.perform(get("/dashboard/widgets/" + d.id())
                                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(u)))
                        .andExpect(status().isOk())
                        .andExpect(content().string(not(containsString("Нет доступа"))));
            }
        }
    }

    @Test
    @WithUserDetails("partner")
    void externalContourHasNoDashboard() throws Exception {
        mvc.perform(get("/dashboard")).andExpect(status().isForbidden());
        mvc.perform(get("/dashboard/widgets/my-tasks")).andExpect(status().isForbidden());
    }

    @Test
    void templatesFollowRoles() {
        assertThat(template("sales")).contains("tips", "deals-open", "deal-tasks-overdue", "deals-funnel")
                .doesNotContain("artifacts-stale", "team-summary", "kb-by-owner");
        assertThat(template("product")).contains("tips", "artifacts-stale", "completeness", "battlecards-to-me")
                .doesNotContain("deals-open", "kb-by-owner");
        assertThat(template("head")).contains("team-summary", "deals-funnel", "kb-by-owner");
        assertThat(template("service")).contains("my-tasks", "notifications").doesNotContain("deals-open", "artifacts-stale", "tips");
        assertThat(template("admin")).contains("artifacts-stale", "kb-by-owner").doesNotContain("deals-open", "team-summary");
    }

    @Test
    void widgetsWithoutRightsAreNotOfferedAndAnswerNoAccess() throws Exception {
        assertThat(catalog.available(user("sales")).stream().map(Def::id)).doesNotContain("artifacts-stale", "kb-by-owner", "team-summary");
        assertThat(catalog.available(user("service")).stream().map(Def::id)).doesNotContain("deals-open", "completeness", "tips");
        assertThat(catalog.available(user("admin")).stream().map(Def::id)).doesNotContain("deals-open");
        mvc.perform(get("/dashboard/widgets/artifacts-stale").with(asUser("sales")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Нет доступа")));
        mvc.perform(get("/dashboard/widgets/deals-open").with(asUser("rnd")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Нет доступа")));
        mvc.perform(get("/dashboard/widgets/team-summary").with(asUser("sales")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Нет доступа")));
        mvc.perform(get("/dashboard/widgets/no-such-widget").with(asUser("sales"))).andExpect(status().isNotFound());
    }

    @Test
    void salesSeesOnlyOwnDealsLeadSeesTeam() throws Exception {
        mvc.perform(get("/dashboard/widgets/deals-flagged").with(asUser("sales"))).andExpect(status().isOk());
        long salesOpen = Long.parseLong(kpi("deals-open", "sales"));
        long headOpen = Long.parseLong(kpi("deals-open", "head"));
        long all = db.queryForObject("""
                select count(*) from crm_deal d join crm_company c on c.id = d.company_id
                where d.state = 'ACTIVE' and d.deleted = false and c.deleted = false and c.team_code = (
                  select team_code from crm_member where user_id = ?)""", Long.class, id("head"));
        long own = db.queryForObject("""
                select count(*) from crm_deal d join crm_company c on c.id = d.company_id
                where d.state = 'ACTIVE' and d.deleted = false and c.deleted = false and (d.owner_id = ?
                  or exists (select 1 from crm_deal_team t where t.deal_id = d.id and t.user_id = ?))""", Long.class, id("sales"), id("sales"));
        assertThat(headOpen).isEqualTo(all);
        assertThat(salesOpen).isEqualTo(own).isLessThan(all);
        // сделка другого менеджера не попадает в списки менеджера
        db.update("update crm_deal set flag = 'RED' where deleted = false");
        mvc.perform(get("/dashboard/widgets/deals-flagged").with(asUser("sales")))
                .andExpect(content().string(containsString("Северной площадке")))
                .andExpect(content().string(not(containsString("Ориона"))));
        mvc.perform(get("/dashboard/widgets/deals-flagged").with(asUser("head")))
                .andExpect(content().string(containsString("Ориона")));
    }

    @Test
    void overdueTaskOnRedDealRaisesCounterAndUrgentTip() throws Exception {
        long deal = db.queryForObject("select d.id from crm_deal d where d.owner_id = ? and d.state = 'ACTIVE' order by d.id limit 1",
                Long.class, id("sales"));
        LocalDate today = dealService.today();
        deals.addTask(deal, id("sales"), "Позвонить по пилоту", "", today.minusDays(3));
        db.update("update crm_deal set flag = 'RED' where id = ?", deal);
        mvc.perform(get("/dashboard/widgets/deal-tasks-overdue").with(asUser("sales")))
                .andExpect(content().string(containsString("Позвонить по пилоту")))
                .andExpect(content().string(containsString("красным флажком: 1")))
                .andExpect(content().string(containsString("lvl-bad")));
        mvc.perform(get("/dashboard/widgets/tips").with(asUser("sales")))
                .andExpect(content().string(containsString("Срочно")))
                .andExpect(content().string(containsString("/dashboard/tips/sales.red-overdue/hide")));
        // скрытая подсказка того же вида не показывается 7 дней
        mvc.perform(post("/dashboard/tips/sales.red-overdue/hide").with(asUser("sales")).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/dashboard/widgets/tips").with(asUser("sales")))
                .andExpect(content().string(not(containsString("sales.red-overdue"))));
        mvc.perform(post("/dashboard/tips/unknown/hide").with(asUser("sales")).with(csrf())).andExpect(status().isNotFound());
    }

    @Test
    void stalledAndNoNextDealsAreCounted() throws Exception {
        db.update("update crm_deal set next_task_id = null where owner_id = ?", id("sales"));
        db.update("delete from crm_deal_task where deal_id in (select id from crm_deal where owner_id = ?)", id("sales"));
        db.update("delete from crm_deal_event where deal_id in (select id from crm_deal where owner_id = ?)", id("sales"));
        db.update("update crm_deal set updated_at = ? where owner_id = ?", java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusDays(40)),
                id("sales"));
        long own = db.queryForObject("select count(*) from crm_deal where owner_id = ? and state = 'ACTIVE' and deleted = false",
                Long.class, id("sales"));
        assertThat(own).isPositive();
        assertThat(Long.parseLong(kpi("deals-no-next", "sales"))).isGreaterThanOrEqualTo(own);
        assertThat(Long.parseLong(kpi("deals-stalled", "sales"))).isGreaterThanOrEqualTo(own);
    }

    @Test
    void layoutIsSavedPerUserAndDropsForbiddenWidgets() throws Exception {
        mvc.perform(post("/dashboard/layout").param("widgets", "artifacts-stale:S,deals-open:L,bogus:M,deals-open:S,deals-funnel:X")
                .with(asUser("sales")).with(csrf())).andExpect(status().isNoContent());
        assertThat(db.queryForObject("select widgets from dashboard_layout where user_id = ?", String.class, id("sales")))
                .isEqualTo("deals-open:L,deals-funnel:L");
        mvc.perform(get("/dashboard").with(asUser("sales")))
                .andExpect(content().string(containsString("data-id=\"deals-open\" data-size=\"L\"")))
                .andExpect(content().string(containsString("size-L")));
        // другие пользователи раскладку не видят
        assertThat(db.queryForObject("select count(*) from dashboard_layout where user_id = ?", Long.class, id("head"))).isZero();
        mvc.perform(post("/dashboard/reset").with(asUser("sales")).with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(db.queryForObject("select count(*) from dashboard_layout where user_id = ?", Long.class, id("sales"))).isZero();
        mvc.perform(post("/dashboard/layout").param("widgets", "deals-open:S").with(asUser("sales"))).andExpect(status().isForbidden());
    }

    @Test
    void lostRightsDropWidgetFromStoredLayout() {
        db.update("insert into dashboard_layout (user_id, widgets, updated_at) values (?, ?, current_timestamp)", id("rnd"),
                "deals-open:S,my-tasks:M,kb-by-owner:L");
        List<Placed> placed = new ru.eltex.producthub.dashboard.service.LayoutService(
                new ru.eltex.producthub.dashboard.repo.DashboardLayoutRepository(db), catalog).layout(user("rnd"));
        assertThat(placed.stream().map(p -> p.def().id())).containsExactly("my-tasks");
    }

    @Test
    void productWidgetsFollowOwnerScope() throws Exception {
        long product = id("product");
        long mine = db.queryForObject("""
                select count(*) from sku s where s.deleted = false
                  and exists (select 1 from sku_owner so where so.sku_id = s.id and so.user_id = ?)""", Long.class, product);
        long all = db.queryForObject("select count(*) from sku where deleted = false", Long.class);
        String own = mine == 0 ? "нет данных" : "по " + mine + " SKU";
        mvc.perform(get("/dashboard/widgets/completeness").with(asUser("product")))
                .andExpect(content().string(containsString(own)));
        mvc.perform(get("/dashboard/widgets/completeness").with(asUser("head")))
                .andExpect(content().string(containsString(all == 0 ? "В каталоге пока нет SKU" : "по " + all + " SKU")));
        // продакт не может подставить чужого владельца
        long head = id("head");
        mvc.perform(get("/dashboard/widgets/completeness").param("owner", String.valueOf(head)).with(asUser("product")))
                .andExpect(content().string(containsString(own)));
    }

    /** U-01: пустая выборка - "нет данных" без цвета статуса, а не "0%" и не зеленый 0. */
    @Test
    void emptySampleShowsNoDataInsteadOfZero() throws Exception {
        long sales = id("sales");
        db.update("delete from sku_owner where user_id = ?", sales);
        db.update("update artifact set owner_id = ? where owner_id = ?", id("admin"), sales);
        for (String w : List.of("completeness", "skus-stale", "artifacts-stale")) {
            mvc.perform(get("/dashboard/widgets/" + w).param("owner", String.valueOf(sales)).with(asUser("head")))
                    .andExpect(content().string(containsString("нет данных")))
                    .andExpect(content().string(containsString("lvl-none")))
                    .andExpect(content().string(not(containsString("lvl-ok"))))
                    .andExpect(content().string(not(containsString("0%"))));
        }
        mvc.perform(get("/dashboard/widgets/completeness").param("owner", String.valueOf(sales)).with(asUser("head")))
                .andExpect(content().string(containsString("У выбранного продакта нет SKU")));
        mvc.perform(get("/dashboard/widgets/lifecycle").param("owner", String.valueOf(sales)).with(asUser("head")))
                .andExpect(content().string(containsString("У выбранного продакта нет SKU")));
        // Подпись под заголовком объясняет, чьи это цифры
        mvc.perform(get("/dashboard").with(asUser("product")))
                .andExpect(content().string(containsString("где вы владелец или совладелец")));
        mvc.perform(get("/dashboard").with(asUser("head")))
                .andExpect(content().string(containsString("по всем продактам")));
    }

    /** U-01: при непустой выборке среднее остается числом. */
    @Test
    void nonEmptySampleKeepsAverage() throws Exception {
        long all = db.queryForObject("select count(*) from sku where deleted = false", Long.class);
        var result = mvc.perform(get("/dashboard/widgets/completeness").with(asUser("head"))).andReturn().getResponse().getContentAsString();
        if (all > 0) {
            assertThat(result).contains("по " + all + " SKU").doesNotContain("нет данных");
        } else {
            assertThat(result).contains("нет данных").contains("В каталоге пока нет SKU");
        }
    }

    @Test
    void dashboardIsAStartPageChoice() throws Exception {
        mvc.perform(get("/settings").with(asUser("sales"))).andExpect(content().string(containsString("value=\"DASHBOARD\"")));
    }

    private String kpi(String widget, String login) throws Exception {
        String html = mvc.perform(get("/dashboard/widgets/" + widget).with(asUser(login))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var m = java.util.regex.Pattern.compile("class=\"dash-kpi-v[^\"]*\"[^>]*>(\\d+)<").matcher(html);
        assertThat(m.find()).as(html).isTrue();
        return m.group(1);
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor asUser(String login) {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(user(login));
    }
}
