package ru.eltex.producthub.crm;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.stringContainsInOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.service.DealService;
import ru.eltex.producthub.settings.Look;
import ru.eltex.producthub.settings.UiTheme;
import ru.eltex.producthub.settings.UserSettingsService;
import ru.eltex.producthub.settings.UserSettingsView;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:crm-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class CrmDealsTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Autowired
    DealService service;

    @Autowired
    UserSettingsService settings;

    @Test
    @WithUserDetails("sales")
    void searchesByLegacyAndCurrentNumbersWithoutShowingAnotherManagersDeal() throws Exception {
        long deal = demo();
        long other = key("select id from crm_deal where legacy_number = 'DEMO-1043'");
        for (String q : List.of("demo-1042", "CRM-" + deal)) {
            mvc.perform(get("/crm/deals").param("q", q))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Wi-Fi на Северной площадке")))
                    .andExpect(content().string(not(containsString("Связь для Ориона"))));
        }
        mvc.perform(get("/crm/deals").param("q", "DEMO-1043"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("По этим условиям сделки не найдены")));
        mvc.perform(get("/crm/deals/{id}", other)).andExpect(status().isNotFound());
        mvc.perform(get("/crm/pipelines")).andExpect(status().isForbidden());
        mvc.perform(get("/crm/deals").param("board", "true").param("direction", "Wi-Fi"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("crm-board")))
                .andExpect(content().string(containsString("185 000 ₽")))
                .andExpect(content().string(not(containsString("6800.00 USD"))));
    }

    @Test
    @WithUserDetails("sales")
    void createsDealAtFirstStageAndKeepsRegistrationIndependentThroughPauseAndSixStages() throws Exception {
        long pipeline = pipeline();
        long company = key("select company_id from crm_deal where legacy_number = 'DEMO-1042'");
        long site = key("select min(id) from crm_site where company_id = ?", company);
        mvc.perform(get("/crm/deals/new").param("company", value(company))).andExpect(status().isOk());
        mvc.perform(post("/crm/deals").with(csrf())
                        .param("name", "Новая сделка").param("pipelineId", value(pipeline)).param("companyId", value(company))
                        .param("siteId", value(site)).param("ownerId", value(owner("sales"))).param("direction", "Wi-Fi")
                        .param("registrationRef", "RP-888").param("registrationUntil", "2026-12-22"))
                .andExpect(status().is3xxRedirection());
        long deal = key("select id from crm_deal where name = 'Новая сделка'");
        List<Long> stages = stages(pipeline);
        assertEquals(stages.getFirst().longValue(), key("select stage_id from crm_deal where id = ?", deal));
        for (long stage : stages.subList(1, stages.size())) {
            mvc.perform(post("/crm/deals/{id}/stage", deal).with(csrf()).param("stage", value(stage)).param("version", value(version(deal))))
                    .andExpect(redirectedUrl("/crm/deals/" + deal));
            assertEquals(stage, key("select stage_id from crm_deal where id = ?", deal));
        }
        mvc.perform(post("/crm/deals/{id}/pause", deal).with(csrf()).param("reason", "Ждем решение")
                        .param("resumeOn", service.today().toString()).param("version", value(version(deal))))
                .andExpect(status().is3xxRedirection());
        assertEquals("PAUSED", db.queryForObject("select state from crm_deal where id = ?", String.class, deal));
        mvc.perform(get("/crm/deals").param("resumeDue", "true")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Новая сделка")));
        mvc.perform(post("/crm/deals/{id}/resume", deal).with(csrf()).param("version", value(version(deal))))
                .andExpect(status().is3xxRedirection());
        assertEquals(stages.getLast().longValue(), key("select stage_id from crm_deal where id = ?", deal));
        assertEquals(LocalDate.of(2026, 12, 22), db.queryForObject("select registration_until from crm_deal where id = ?", LocalDate.class, deal));
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(status().isOk())
                .andExpect(content().string(containsString("RP-888")))
                .andExpect(content().string(containsString("КП согласовано")));
    }

    @Test
    @WithUserDetails("head")
    void draftDoesNotRestrictExistingMovesUntilPublishedAndThenBothEndpointsEnforceIt() throws Exception {
        long pipeline = pipeline();
        long deal = demo();
        List<Long> stages = stages(pipeline);
        long from = stages.get(0);
        long to = stages.get(1);
        mvc.perform(get("/crm/pipelines/{id}", pipeline)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Черновик правил и стадий")));
        rule(pipeline, from, to, "SITE", "Проверить наличие проекта");
        assertEquals(0, key("select count(*) from crm_transition_rule where pipeline_id = ? and is_draft = false", pipeline));
        mvc.perform(post("/crm/pipelines/{id}/preview", pipeline).with(csrf())
                        .param("number", "CRM-" + deal).param("stage", value(to)))
                .andExpect(redirectedUrl("/crm/pipelines/" + pipeline));
        assertEquals(from, key("select stage_id from crm_deal where id = ?", deal));
        assertEquals(0, key("select count(*) from crm_deal_task where deal_id = ? and title = 'Проверить наличие проекта'", deal));
        mvc.perform(get("/crm/pipelines/{id}", pipeline)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Проверить наличие проекта")));
        publish(pipeline);
        String missingSite = "Выберите филиал или площадку перед переходом.";
        mvc.perform(post("/crm/deals/{id}/stage/board", deal).with(csrf())
                        .param("stage", value(to)).param("version", value(version(deal))))
                .andExpect(status().isConflict()).andExpect(content().string(missingSite));
        mvc.perform(post("/crm/deals/{id}/stage", deal).with(csrf())
                        .param("stage", value(to)).param("version", value(version(deal))))
                .andExpect(redirectedUrl("/crm/deals/" + deal));
        assertEquals(from, key("select stage_id from crm_deal where id = ?", deal));
        mvc.perform(get("/crm/deals/{id}", deal).flashAttr("error", "crm.deal.error.need.SITE"))
                .andExpect(status().isOk()).andExpect(content().string(containsString(missingSite)));

        db.update("update crm_deal set site_id = (select min(id) from crm_site where company_id = crm_deal.company_id) where id = ?", deal);
        long version = version(deal);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/crm/deals/{id}/stage/board", deal).with(csrf())
                            .param("stage", value(to)).param("version", value(version)))
                    .andExpect(status().isNoContent());
        }
        assertEquals(1, key("select count(*) from crm_deal_task where deal_id = ? and title = 'Проверить наличие проекта'", deal));
        assertEquals(1, key("select count(*) from crm_deal_event where deal_id = ? and kind = 'STAGE'", deal));
    }

    @Test
    @WithUserDetails("head")
    void publishesStageRenameAndRequiresExplicitReplacementForOpenDeals() throws Exception {
        long pipeline = pipeline();
        List<Long> stages = stages(pipeline);
        long old = stages.get(0);
        long replacement = stages.get(1);
        long deal = demo();
        mvc.perform(post("/crm/pipelines/{id}/stages/{stage}", pipeline, old).with(csrf())
                        .param("name", "Исходная стадия").param("order", "10").param("revision", value(revision(pipeline))))
                .andExpect(redirectedUrl("/crm/pipelines/" + pipeline));
        long before = revision(pipeline);
        publish(pipeline);
        assertEquals(before, revision(pipeline));
        assertEquals(old, key("select stage_id from crm_deal where id = ?", deal));
        mvc.perform(post("/crm/pipelines/{id}/stages/{stage}", pipeline, old).with(csrf())
                        .param("name", "Исходная стадия").param("order", "10").param("revision", value(revision(pipeline)))
                        .param("replacement", value(replacement)))
                .andExpect(redirectedUrl("/crm/pipelines/" + pipeline));
        mvc.perform(post("/crm/pipelines/{id}/stages/{stage}", pipeline, replacement).with(csrf())
                        .param("name", "Новая квалификация").param("order", "5").param("active", "true")
                        .param("revision", value(revision(pipeline))))
                .andExpect(redirectedUrl("/crm/pipelines/" + pipeline));
        publish(pipeline);
        assertEquals(replacement, key("select stage_id from crm_deal where id = ?", deal));
        assertEquals("Первичный контакт", db.queryForObject("select old_value from crm_deal_event where deal_id = ? and kind = 'STAGE'", String.class, deal));
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(status().isOk()).andExpect(content().string(containsString("Новая квалификация")));
    }

    @Test
    @WithUserDetails("sales")
    void completesNextStepAndKeepsItsHistoryAndWorkListSeparateFromOtherManagers() throws Exception {
        long deal = demo();
        long next = key("select next_task_id from crm_deal where id = ?", deal);
        mvc.perform(get("/crm/deals/work")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Уточнить перечень площадок")));
        mvc.perform(post("/crm/deals/{id}/tasks/{task}/complete", deal, next).with(csrf())).andExpect(status().is3xxRedirection());
        assertNull(db.queryForObject("select next_task_id from crm_deal where id = ?", Long.class, deal));
        mvc.perform(get("/crm/deals").param("noNext", "true")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Wi-Fi на Северной площадке")));
        mvc.perform(post("/crm/deals/{id}/tasks", deal).with(csrf()).param("title", "Отправить спецификацию")
                        .param("assignee", value(owner("sales"))).param("dueOn", service.today().plusDays(1).toString()).param("next", "true"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals/work").param("view", "UPCOMING")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Отправить спецификацию")))
                .andExpect(content().string(not(containsString("Уточнить перечень площадок"))));
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("id=\"task-" + next + "\""))));
    }

    @Test
    @WithUserDetails("sales")
    void versionsProposalsAndRecordsPartnerAndPilotWithoutChangingStage() throws Exception {
        long deal = demo();
        long stage = key("select stage_id from crm_deal where id = ?", deal);
        mvc.perform(post("/crm/deals/{id}/parties", deal).with(csrf()).param("name", "Демо Интегратор")
                        .param("kind", "PARTNER").param("position", "10").param("role", "Интеграция"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals").param("partner", "Демо Интегратор")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Wi-Fi на Северной площадке")));
        for (String edition : List.of("v1", "v2")) {
            mvc.perform(post("/crm/deals/{id}/proposals", deal).with(csrf()).param("edition", edition)
                            .param("recipient", "Демо Интегратор").param("sentOn", "2026-12-04")
                            .param("url", "https://example.test/offer/" + edition))
                    .andExpect(status().is3xxRedirection());
        }
        long proposal = key("select id from crm_deal_proposal where edition = 'v2' and deal_id = ?", deal);
        mvc.perform(post("/crm/deals/{id}/proposals/{proposal}/confirm", deal, proposal).with(csrf()).param("confirmedOn", "2026-12-05"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/crm/deals/{id}/events", deal).with(csrf()).param("kind", "PILOT").param("eventOn", "2026-12-05")
                        .param("text", "Провели проверку на площадке")).andExpect(status().is3xxRedirection());
        assertEquals(stage, key("select stage_id from crm_deal where id = ?", deal));
        assertEquals(1, key("select count(*) from crm_deal_proposal where deal_id = ? and confirmed_on is not null", deal));
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(status().isOk())
                .andExpect(content().string(containsString("https://example.test/offer/v1")))
                .andExpect(content().string(containsString("Провели проверку на площадке")));
    }

    @Test
    @WithUserDetails("head")
    void opensArchivePagesWithTwoHundredThousandSyntheticDeals() throws Exception {
        long first = demo();
        db.update("""
                insert into crm_deal (company_id, pipeline_id, stage_id, owner_id, name, direction, state, outcome)
                select d.company_id, d.pipeline_id, d.stage_id, d.owner_id, concat('Архивная сделка ', r.n),
                    d.direction, 'CLOSED', 'WON'
                from crm_deal d cross join (%s) r where d.id = ?
                """.formatted(numbers(200000)), first);
        var result = mvc.perform(get("/crm/deals").param("state", "CLOSED").param("page", "199"))
                .andExpect(status().isOk()).andReturn();
        var page = (Page<?>) result.getModelAndView().getModel().get("page");
        assertEquals(200000, page.getTotalElements());
        assertEquals(25, page.getNumberOfElements());
        for (String number : List.of("CRM-" + first, "DEMO-1042")) {
            mvc.perform(get("/crm/deals").param("q", number)).andExpect(status().isOk())
                    .andExpect(content().string(containsString("Wi-Fi на Северной площадке")));
        }
    }

    @Test
    @WithUserDetails("head")
    void deskAndDealScreensRenderInBothThemes() throws Exception {
        long user = owner("head");
        long deal = demo();
        long pipeline = pipeline();
        Look defaultLook = Look.DEFAULT;
        for (UiTheme theme : UiTheme.values()) {
            Look look = new Look(theme, defaultLook.mode(), defaultLook.palette(), defaultLook.background(),
                    defaultLook.wallpaper(), null, defaultLook.blur(), defaultLook.dim());
            settings.save(user, UserSettingsView.DEFAULTS.withLook(look));
            for (String page : List.of("/crm/deals", "/crm/deals?board=true", "/crm/deals/" + deal,
                    "/crm/deals/new", "/crm/deals/" + deal + "/edit", "/crm/deals/work", "/crm/pipelines/" + pipeline)) {
                mvc.perform(get(page)).andExpect(status().isOk())
                        .andExpect(content().string(theme == UiTheme.MODERN
                                ? containsString("theme-modern") : not(containsString("theme-modern"))));
            }
        }
        settings.save(user, UserSettingsView.DEFAULTS);
    }

    @Test
    @WithUserDetails("sales")
    void registryAndWorkQueuePutControlsBelowTheHeading() throws Exception {
        mvc.perform(get("/crm/deals").param("q", "DEMO-1042").param("board", "true").param("direction", "Wi-Fi"))
                .andExpect(status().isOk())
                .andExpect(content().string(stringContainsInOrder("<h1>Сделки</h1>", "class=\"crm-section-nav\"",
                        "aria-label=\"CRM\"", "class=\"seg-row\" role=\"radiogroup\"", "data-seg-submit",
                        "name=\"board\" value=\"true\" checked=\"checked\"", ">Канбан</span>",
                        "class=\"crm-list-search\"", "value=\"DEMO-1042\"", "class=\"crm-filter-chips\"", "Wi-Fi", "id=\"crm-board\"")));
        mvc.perform(get("/crm/deals/work").param("view", "OVERDUE"))
                .andExpect(status().isOk())
                .andExpect(content().string(stringContainsInOrder("<h1>Задачи по продажам</h1>", "class=\"crm-section-nav\"",
                        "class=\"crm-work-tools\"", "class=\"seg-row\" role=\"radiogroup\"", "data-seg-submit",
                        "name=\"view\" value=\"OVERDUE\" checked=\"checked\"", ">Просрочено</span>")));
    }

    @Test
    @WithUserDetails("head")
    void headSeesAllDealsByDefaultAndRemembersTheSwitchBetweenVisits() throws Exception {
        mvc.perform(get("/crm/deals")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<p class=\"crm-data-scope\">Все сделки</p>")))
                .andExpect(content().string(containsString("name=\"mine\" value=\"false\" checked=\"checked\"")))
                .andExpect(content().string(containsString("Wi-Fi на Северной площадке")))
                .andExpect(content().string(not(containsString("Показать мои"))));
        mvc.perform(get("/crm/deals").param("mine", "true")).andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"mine\" value=\"true\" checked=\"checked\"")));
        mvc.perform(get("/crm/deals")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<p class=\"crm-data-scope\">Мои сделки</p>")))
                .andExpect(content().string(not(containsString("Wi-Fi на Северной площадке"))));
        mvc.perform(get("/crm/deals").param("mine", "false")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Wi-Fi на Северной площадке")));
        mvc.perform(get("/crm/deals")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<p class=\"crm-data-scope\">Все сделки</p>")));
    }

    @Test
    @WithUserDetails("sales")
    void managerHasNoSwitchAndCannotWidenScopeWithTheParameter() throws Exception {
        mvc.perform(get("/crm/deals").param("mine", "false")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<p class=\"crm-data-scope\">Мои сделки</p>")))
                .andExpect(content().string(not(containsString("name=\"mine\""))))
                .andExpect(content().string(not(containsString("Связь для Ориона"))));
        assertEquals(0, db.queryForObject("select count(*) from crm_deal_scope_pref", Integer.class));
    }

    @Test
    @WithUserDetails("sales")
    void salesPlanDoesNotShowTheExplanation() throws Exception {
        mvc.perform(get("/crm/plan")).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Считаем только оборудование"))));
    }

    @Test
    @WithUserDetails("head")
    void headCanNarrowToPersonalScopeAndReturnToWorkPosition() throws Exception {
        mvc.perform(get("/crm/deals").param("mine", "true")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<p class=\"crm-data-scope\">Мои сделки</p>")))
                .andExpect(content().string(not(containsString("Wi-Fi на Северной площадке"))));
        String returnTo = "/crm/deals/work?view=OVERDUE&mine=true#task-10";
        mvc.perform(get("/crm/deals/{id}", demo()).param("back", returnTo)).andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/crm/deals/work?view=OVERDUE&amp;mine=true#task-10\"")))
                .andExpect(content().string(containsString("В рабочий список")));
        mvc.perform(get("/crm/deals/{id}", demo()).param("back", "//invalid.example/"))
                .andExpect(content().string(containsString("href=\"/crm/deals\">К сделкам")));
    }

    @Test
    @WithUserDetails("head")
    void pipelineCanMoveStageBeforePublishing() throws Exception {
        long id = pipeline();
        List<Long> initial = stages(id);
        long revision = revision(id);
        mvc.perform(post("/crm/pipelines/{id}/stages/{stage}/move", id, initial.get(1)).with(csrf())
                        .param("revision", value(revision)).param("up", "true"))
                .andExpect(redirectedUrl("/crm/pipelines/" + id));
        assertEquals(initial.get(1), db.queryForObject(
                "select id from crm_stage where pipeline_id = ? order by draft_order, id limit 1", Long.class, id));
        assertEquals(initial.getFirst(), stages(id).getFirst());
        assertEquals(revision + 1, revision(id));
    }

    @Test
    @WithUserDetails("sales")
    void longKanbanColumnKeepsItsCountAndLinksToTheFilteredRegistry() throws Exception {
        long deal = demo();
        db.update("""
                insert into crm_deal (company_id, pipeline_id, stage_id, owner_id, name, direction, state)
                select d.company_id, d.pipeline_id, d.stage_id, d.owner_id,
                    concat('Длинное название для проверки канбана ', r.n), d.direction, 'ACTIVE'
                from crm_deal d cross join (%s) r where d.id = ?
                """.formatted(numbers(30)), deal);
        mvc.perform(get("/crm/deals").param("board", "true").param("direction", "Wi-Fi"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"count\">31")))
                .andExpect(content().string(containsString("direction=Wi-Fi")))
                .andExpect(content().string(containsString("Длинное название для проверки канбана")));
    }

    private void rule(long pipeline, long from, long to, String field, String task) throws Exception {
        mvc.perform(post("/crm/pipelines/{id}/rules", pipeline).with(csrf()).param("revision", value(revision(pipeline)))
                        .param("from", value(from)).param("to", value(to)).param("requiredField", field)
                        .param("taskTitle", task).param("taskDays", "3").param("taskAssignee", "OWNER"))
                .andExpect(redirectedUrl("/crm/pipelines/" + pipeline));
    }

    private void publish(long pipeline) throws Exception {
        mvc.perform(post("/crm/pipelines/{id}/publish", pipeline).with(csrf()).param("revision", value(revision(pipeline))))
                .andExpect(redirectedUrl("/crm/pipelines/" + pipeline));
    }

    @Test
    @WithUserDetails("head")
    void leaderCanSetAndClearFlags() throws Exception {
        long deal = demo();
        mvc.perform(post("/crm/deals/{id}/flag", deal).with(csrf()).param("flag", "RED"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals").param("board", "true"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("crm-flag-RED")));
        mvc.perform(post("/crm/deals/{id}/flag", deal).with(csrf()).param("flag", "NONE"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    @WithUserDetails("sales")
    void managerCannotSetFlag() throws Exception {
        mvc.perform(post("/crm/deals/{id}/flag", demo()).with(csrf()).param("flag", "RED"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails("sales")
    void taskBoardMovesAndArchivesTasks() throws Exception {
        long deal = demo();
        long task = key("select next_task_id from crm_deal where id = ?", deal);
        mvc.perform(post("/crm/deals/{id}/tasks/{task}/status", deal, task).with(csrf()).param("status", "IN_PROGRESS"))
                .andExpect(status().is3xxRedirection());
        assertEquals("IN_PROGRESS", db.queryForObject("select status from crm_deal_task where id = ?", String.class, task));
        mvc.perform(get("/crm/deals/work")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Уточнить перечень площадок")));
        mvc.perform(post("/crm/deals/{id}/tasks/{task}/archive", deal, task).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertEquals(Boolean.TRUE, db.queryForObject("select archived from crm_deal_task where id = ?", Boolean.class, task));
        assertNull(db.queryForObject("select next_task_id from crm_deal where id = ?", Long.class, deal));
        mvc.perform(get("/crm/deals/work/archive")).andExpect(status().isOk());
    }

    @Test
    @WithUserDetails("sales")
    void archiveSearchGroupsByClosureDateAndDeadlineModeIsSaved() throws Exception {
        long deal = demo();
        mvc.perform(post("/crm/deals/{id}/tasks", deal).with(csrf())
                .param("title", "Проверить срок").param("assignee", value(owner("sales")))
                .param("dueOn", "2027-01-02").param("dueMode", "BEFORE"))
                .andExpect(status().is3xxRedirection());
        long task = key("select id from crm_deal_task where title = 'Проверить срок'");
        assertEquals("BEFORE", db.queryForObject("select due_mode from crm_deal_task where id = ?", String.class, task));
        mvc.perform(get("/crm/deals/work")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Проверить срок")))
                .andExpect(content().string(containsString("До")));
        db.update("update crm_deal_task set status = 'DONE', done_at = TIMESTAMP '2026-12-05 13:15:00' where id = ?", task);
        mvc.perform(post("/crm/deals/{id}/tasks/{task}/archive", deal, task).with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals/work/archive").param("q", "ПРОВЕРИТЬ"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("05.12.2026")))
                .andExpect(content().string(containsString("Проверить срок")));
        mvc.perform(get("/crm/deals/work/archive").param("q", "Несуществующая задача"))
                .andExpect(status().isOk()).andExpect(content().string(not(containsString("Проверить срок"))));
    }

    @Test
    @WithUserDetails("sales")
    void dealCanBeCreatedWithoutSiteAndRejectsAnotherCompanySite() throws Exception {
        long company = key("select company_id from crm_deal where legacy_number = 'DEMO-1042'");
        long otherCompany = key("select company_id from crm_deal where legacy_number = 'DEMO-1043'");
        db.update("insert into crm_site (company_id, kind, name, city, address) values (?, 'BRANCH', 'Чужой филиал', '', '')", otherCompany);
        long otherSite = key("select min(s.id) from crm_site s where s.company_id = ?", otherCompany);
        mvc.perform(post("/crm/deals").with(csrf()).param("name", "Без филиала")
                        .param("pipelineId", value(pipeline())).param("companyId", value(company))
                        .param("ownerId", value(owner("sales"))).param("direction", "Wi-Fi"))
                .andExpect(status().is3xxRedirection());
        long deal = key("select id from crm_deal where name = 'Без филиала'");
        assertNull(db.queryForObject("select site_id from crm_deal where id = ?", Long.class, deal));
        mvc.perform(post("/crm/deals").with(csrf()).param("name", "Чужой филиал")
                        .param("pipelineId", value(pipeline())).param("companyId", value(company))
                        .param("siteId", value(otherSite)).param("ownerId", value(owner("sales"))).param("direction", "Wi-Fi"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Выберите площадку из карточки этой компании")));
    }

    @Test
    @WithUserDetails("sales")
    void dealWithManyTasksUsesEarliestOpenTaskAndShowsBoardStatus() throws Exception {
        long deal = demo();
        long original = key("select next_task_id from crm_deal where id = ?", deal);
        for (int i = 0; i < 24; i++) {
            mvc.perform(post("/crm/deals/{id}/tasks", deal).with(csrf())
                            .param("title", "Задача " + i).param("assignee", value(owner("sales")))
                            .param("dueOn", service.today().plusDays(i + 1).toString()))
                    .andExpect(status().is3xxRedirection());
        }
        long task = key("select id from crm_deal_task where deal_id = ? and title = 'Задача 0'", deal);
        mvc.perform(post("/crm/deals/{id}/tasks/{task}/status", deal, task).with(csrf()).param("status", "IN_PROGRESS"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Задача 23")))
                .andExpect(content().string(containsString("В работе")))
                .andExpect(content().string(not(containsString("Следующий шаг"))));
        mvc.perform(post("/crm/deals/{id}/tasks/{task}/complete", deal, original).with(csrf()))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals").param("board", "true")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Задача 0")));
    }

    @Test
    @WithUserDetails("sales")
    void dealFormPreservesOldScheduleAndOffersQuarters() throws Exception {
        long deal = demo();
        db.update("update crm_deal set expected_date_source = ? where id = ?", "Весна 2028", deal);
        mvc.perform(get("/crm/deals/{id}/edit", deal)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Весна 2028")))
                .andExpect(content().string(containsString("Q ")));
    }

    @Test
    @WithUserDetails("head")
    void taskFlagReflectsDealFlag() throws Exception {
        long deal = demo();
        mvc.perform(post("/crm/deals/{id}/flag", deal).with(csrf()).param("flag", "YELLOW"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals/work")).andExpect(status().isOk())
                .andExpect(content().string(containsString("crm-flag-YELLOW")));
        mvc.perform(post("/crm/deals/{id}/flag", deal).with(csrf()).param("flag", "NONE"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals/work")).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("crm-flag-YELLOW"))));
    }

    @Test
    @WithUserDetails("head")
    void completedTasksOnlyAppearInAllDateView() throws Exception {
        long deal = demo();
        long task = key("select next_task_id from crm_deal where id = ?", deal);
        db.update("update crm_deal_task set due_on = ? where id = ?", service.today().minusDays(3), task);
        mvc.perform(post("/crm/deals/{id}/tasks/{task}/complete", deal, task).with(csrf()))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals/work").param("view", "ALL"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("id=\"task-" + task + "\"")));
        mvc.perform(get("/crm/deals/work").param("view", "OVERDUE"))
                .andExpect(status().isOk()).andExpect(content().string(not(containsString("id=\"task-" + task + "\""))));
        db.update("update crm_deal_task set due_on = ? where id = ?", service.today().plusDays(3), task);
        mvc.perform(get("/crm/deals/work").param("view", "UPCOMING"))
                .andExpect(status().isOk()).andExpect(content().string(not(containsString("id=\"task-" + task + "\""))));
    }

    private List<Long> stages(long pipeline) {
        return db.queryForList("select id from crm_stage where pipeline_id = ? order by sort_order", Long.class, pipeline);
    }

    private long demo() {
        return key("select id from crm_deal where legacy_number = 'DEMO-1042'");
    }

    private long pipeline() {
        return key("select pipeline_id from crm_deal where legacy_number = 'DEMO-1042'");
    }

    private long owner(String login) {
        return key("select id from app_user where login = ?", login);
    }

    private long version(long deal) {
        return key("select version from crm_deal where id = ?", deal);
    }

    private long revision(long pipeline) {
        return key("select draft_version from crm_pipeline where id = ?", pipeline);
    }

    private long key(String query, Object... args) {
        return db.queryForObject(query, Long.class, args);
    }

    private static String value(long number) {
        return Long.toString(number);
    }

    /** Ряд чисел 1..count одним SQL, который работает и в H2, и в PostgreSQL (system_range есть только в H2). */
    private static String numbers(int count) {
        return "with recursive r(n) as (select 1 union all select n + 1 from r where n < " + count + ") select n from r";
    }
}
