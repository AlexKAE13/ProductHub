package ru.eltex.producthub.crm;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;
import ru.eltex.producthub.security.User;
import ru.eltex.producthub.security.UserRepository;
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
class CrmCompaniesTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Autowired
    UserSettingsService settings;

    @Autowired
    UserRepository users;

    @Test
    @WithUserDetails("sales")
    void managerSearchesOnlyAssignedCompaniesAndCannotOpenOrChangeAnotherCard() throws Exception {
        long other = company("Орион Проект (демо)");
        mvc.perform(get("/crm").param("q", "0000 0000 01"))
                .andExpect(status().isOk())
                .andExpect(header().string("Server-Timing", containsString("app;dur=")))
                .andExpect(content().string(containsString("Северный Контур (демо)")))
                .andExpect(content().string(not(containsString("Мои компании"))));
        mvc.perform(get("/crm").param("q", "0000000002"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Орион Проект"))));
        mvc.perform(get("/crm/companies/{id}", other)).andExpect(status().isNotFound());
        mvc.perform(get("/crm/companies/{id}", company("Северный Контур (демо)")).param("edit", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/contacts/new")))
                .andExpect(content().string(not(containsString("/assignments"))));
        mvc.perform(post("/crm/companies/{id}/sites", other).with(csrf())
                        .param("kind", "SITE").param("name", "Чужая площадка"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/crm/companies/{id}/assignments", company("Северный Контур (демо)")).with(csrf())
                        .param("scopeId", "0").param("direction", "ШПД").param("userId", user("sales")))
                .andExpect(status().isForbidden());

        mvc.perform(post("/crm/companies/{id}/legal", company("Северный Контур (демо)")).with(csrf())
                        .param("name", "Попытка дубля").param("country", "RU").param("identifierType", "ИНН")
                        .param("identifierNumber", "0000000002"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Не удалось сохранить реквизит")))
                .andExpect(content().string(not(containsString("Орион Проект"))));
    }

    @Test
    @WithUserDetails("service")
    void internalHubRoleDoesNotGrantCrmAccess() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(content().string(not(containsString("href=\"/crm\""))));
        mvc.perform(get("/crm")).andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails("product")
    void productManagerSeesCrmAsTeamLead() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(content().string(containsString("href=\"/crm\"")));
        mvc.perform(get("/crm/companies")).andExpect(status().isOk());
        mvc.perform(get("/crm/deals")).andExpect(status().isOk());
        assertEquals("sales:true", member(Long.parseLong(user("product"))));
    }

    @Test
    @WithUserDetails("admin")
    void generalAdministratorIsNotAutomaticallyACrmMember() throws Exception {
        mvc.perform(get("/crm/companies")).andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails("sales")
    void managerCreatesCompanyAddsLegalEntityAndGetsLinkOnDuplicate() throws Exception {
        mvc.perform(get("/crm/companies/new")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Добавить компанию")));
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Демо Телеком")
                        .param("region", "Сибирь").param("industry", "Телеком").param("category", "Заказчик"))
                .andExpect(status().is3xxRedirection());
        long id = company("Демо Телеком");
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Демо Телеком"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Подтверждаю создание отдельной записи")));
        mvc.perform(get("/crm/companies/{id}/legal/new", id)).andExpect(status().isOk());
        mvc.perform(post("/crm/companies/{id}/legal", id).with(csrf())
                        .param("name", "Демо Телеком ООО").param("country", "ru").param("identifierType", "инн")
                        .param("identifierNumber", "0000 0001 99"))
                .andExpect(redirectedUrl("/crm/companies/" + id + "?edit=true"));
        mvc.perform(post("/crm/companies/{id}/legal", company("Северный Контур (демо)")).with(csrf())
                        .param("name", "Дубликат").param("country", "RU").param("identifierType", "ИНН")
                        .param("identifierNumber", "0000000199"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Юрлицо с таким реквизитом уже есть")))
                .andExpect(content().string(containsString("href=\"/crm/companies/" + id + "\"")));
        mvc.perform(get("/crm/companies/{id}/sites/new", id)).andExpect(status().isOk());
        mvc.perform(post("/crm/companies/{id}/sites", id).with(csrf()).param("kind", "BRANCH").param("name", "Филиал"))
                .andExpect(redirectedUrl("/crm/companies/" + id + "?edit=true"));
        mvc.perform(get("/crm/companies/{id}", id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Демо Телеком ООО")))
                .andExpect(content().string(containsString("Филиал")))
                .andExpect(content().string(containsString("Создание компании")));
        mvc.perform(post("/crm/companies/{id}/edit", id).with(csrf()).param("version", "0").param("name", "Демо Телеком 2"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/crm/companies/{id}/edit", id).with(csrf()).param("version", "0").param("name", "Устаревшая форма"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Запись уже изменилась")));
    }

    @Test
    @WithUserDetails("head")
    void headFiltersAndTransfersOneDirectionWithHistory() throws Exception {
        long id = company("Северный Контур (демо)");
        mvc.perform(get("/crm").param("owner", user("crm-demo-sales")).param("region", "сибирь")
                        .param("industry", "Промышленность").param("category", "Заказчик").param("channel", "Прямой"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Компании команды"))))
                .andExpect(content().string(containsString("Северный Контур")))
                .andExpect(content().string(not(containsString("Орион Проект"))));
        mvc.perform(post("/crm/companies/{id}/assignments", id).with(csrf())
                        .param("scopeId", "0").param("direction", "Wi-Fi").param("userId", user("crm-demo-sales"))
                        .param("previousUserId", user("sales")))
                .andExpect(redirectedUrl("/crm/companies/" + id + "?edit=true"));
        mvc.perform(get("/crm/companies/{id}", id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Менеджер по продажам (sales)")))
                .andExpect(content().string(containsString("Тест Менеджер CRM 2 (crm-demo-sales)")))
                .andExpect(content().string(containsString(">head<")))
                .andExpect(content().string(containsString("ШПД")));
        assertEquals(2, db.queryForObject("select count(*) from crm_assignment where company_id = ?", Integer.class, id));
    }

    @Test
    @WithUserDetails("sales")
    void sameContactCanBeEditedAndUnlinkedFromOneOfTwoSites() throws Exception {
        long id = company("Северный Контур (демо)");
        long contact = db.queryForObject("select id from crm_contact where company_id = ?", Long.class, id);
        long site = db.queryForObject("select id from crm_site where company_id = ? and kind = 'BRANCH'", Long.class, id);
        mvc.perform(get("/crm/companies/{id}/contacts/{contact}/edit", id, contact))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Сибирский филиал")))
                .andExpect(content().string(containsString("Площадка Северная")));
        mvc.perform(post("/crm/companies/{id}/contacts/{contact}/edit", id, contact).with(csrf())
                        .param("version", "0").param("name", "Тестовый контакт").param("phone", "+70000000000")
                        .param("siteIds", Long.toString(site)))
                .andExpect(redirectedUrl("/crm/companies/" + id + "?edit=true"));
        assertEquals(1, db.queryForObject("select count(*) from crm_contact_site where contact_id = ?", Integer.class, contact));
        assertEquals(1, db.queryForObject("select count(*) from crm_contact where company_id = ?", Integer.class, id));
        mvc.perform(get("/crm/companies/{id}", id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("+70000000000")));
    }

    @Test
    @WithUserDetails("head")
    void companyActionsAppearOnlyInEditMode() throws Exception {
        long id = company("Северный Контур (демо)");
        String card = "/crm/companies/" + id;
        mvc.perform(get(card)).andExpect(status().isOk())
                .andExpect(content().string(containsString(card + "?edit=true")))
                .andExpect(content().string(containsString("Тестовый контакт")))
                .andExpect(content().string(not(containsString(card + "/edit"))))
                .andExpect(content().string(not(containsString(card + "/legal/new"))))
                .andExpect(content().string(not(containsString(card + "/sites/new"))))
                .andExpect(content().string(not(containsString(card + "/contacts/"))))
                .andExpect(content().string(not(containsString(card + "/assignments"))));
        mvc.perform(get(card).param("edit", "true")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Готово")))
                .andExpect(content().string(containsString(card + "/edit")))
                .andExpect(content().string(containsString(card + "/legal/new")))
                .andExpect(content().string(containsString(card + "/sites/new")))
                .andExpect(content().string(containsString(card + "/contacts/new")))
                .andExpect(content().string(containsString(card + "/assignments")));
        mvc.perform(get(card + "/legal/new")).andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"" + card + "?edit=true\"")));
    }

    @Test
    @WithUserDetails("head")
    void listCardAndFormRenderInBothThemes() throws Exception {
        long userId = Long.parseLong(user("head"));
        long companyId = company("Северный Контур (демо)");
        Look defaults = Look.DEFAULT;
        for (UiTheme theme : UiTheme.values()) {
            Look look = new Look(theme, defaults.mode(), defaults.palette(), defaults.background(),
                    defaults.wallpaper(), null, defaults.blur(), defaults.dim());
            settings.save(userId, UserSettingsView.DEFAULTS.withLook(look));
            for (String page : new String[]{"/crm", "/crm/companies/" + companyId, "/crm/companies/new",
                    "/crm/companies/" + companyId + "?edit=true",
                    "/crm/companies/" + companyId + "?tab=structure", "/crm/companies/" + companyId + "?tab=people&edit=true"}) {
                mvc.perform(get(page)).andExpect(status().isOk())
                        .andExpect(content().string(theme == UiTheme.MODERN
                                ? containsString("theme-modern") : not(containsString("theme-modern"))));
            }
        }
        settings.save(userId, UserSettingsView.DEFAULTS);
    }

    @Test
    @WithUserDetails("head")
    void toolbarReplacesAddActionOnlyWhenFiltersAreApplied() throws Exception {
        mvc.perform(get("/crm/companies").param("q", "Контур").param("region", "  "))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Добавить компанию")))
                .andExpect(content().string(not(containsString("Сбросить фильтры"))))
                .andExpect(content().string(containsString("Северный Контур (демо)")));
        mvc.perform(get("/crm/companies").param("q", "Контур").param("region", "Сибирь").param("channel", "Прямой"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Фильтры. Применено: 2")))
                .andExpect(content().string(containsString("Сбросить фильтры")))
                .andExpect(content().string(containsString("/crm/companies#crm-company-filters-toggle")))
                .andExpect(content().string(containsString("name=\"q\" value=\"Контур\"")))
                .andExpect(content().string(not(containsString("Добавить компанию"))));
        mvc.perform(get("/crm/companies").param("q", "0000 0000 01").header("HX-Request", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Северный Контур (демо)")))
                .andExpect(content().string(not(containsString("crm-list-toolbar"))));
        mvc.perform(get("/crm/companies").param("q", "абракадабра").header("HX-Request", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Найдено компаний: 0")));
    }

    @Test
    @WithUserDetails("head")
    void openingAndEditingACompanyRetainsSearchFiltersSortAndPage() throws Exception {
        String team = db.queryForObject("select team_code from crm_company where id = ?", String.class,
                company("Северный Контур (демо)"));
        for (int i = 0; i < 26; i++) {
            db.update("""
                    insert into crm_company (team_code, name, category, region, industry, channel)
                    values (?, ?, 'Заказчик', 'Сибирь', 'Промышленность', 'Прямой')
                    """, team, "Контур + %02d".formatted(i));
        }

        String list = "/crm/companies?q=%D0%9A%D0%BE%D0%BD%D1%82%D1%83%D1%80+%2B&region=%D0%A1%D0%B8%D0%B1%D0%B8%D1%80%D1%8C&descending=true&page=1";
        String html = mvc.perform(get("/crm/companies").param("q", "Контур +").param("region", "Сибирь")
                        .param("descending", "true").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("aria-sort=\"descending\"")))
                .andExpect(content().string(not(containsString("Контур + 01"))))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String card = "/crm/companies/" + company("Контур + 00");
        var link = Pattern.compile("href=\"(" + card + "[?]from=[^\"]+)\">Контур \\+ 00").matcher(html);
        assertTrue(link.find(), html);
        String cardAddress = HtmlUtils.htmlUnescape(link.group(1));
        String backLink = "href=\"" + list.replace("&", "&amp;") + "\">К компаниям";
        mvc.perform(get(URI.create(cardAddress)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(backLink)));
        mvc.perform(get(URI.create(cardAddress + "&edit=true")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(backLink)));
        mvc.perform(get(card).param("from", "https://example.com/crm/companies?q=Контур"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/crm/companies\">К компаниям")));
    }

    @Test
    @WithUserDetails("sales")
    void companyMapsUseSeparateVersionsAndRejectForeignSources() throws Exception {
        long id = company("Северный Контур (демо)");
        long other = company("Орион Проект (демо)");
        long contact = db.queryForObject("select id from crm_contact where company_id = ?", Long.class, id);
        long site = db.queryForObject("select min(id) from crm_site where company_id = ?", Long.class, id);
        long foreignLegal = db.queryForObject("select id from crm_legal_entity where company_id = ?", Long.class, other);
        String companyMap = "/crm/companies/" + id + "/maps/";
        String companyPage = "/crm/companies/" + id;
        mvc.perform(get(companyPage)).andExpect(status().isOk())
                .andExpect(content().string(containsString("block crm-company-summary")))
                .andExpect(content().string(containsString("?tab=structure")))
                .andExpect(content().string(containsString("?tab=people")));
        mvc.perform(get(companyPage).param("tab", "people").param("edit", "true").param("context", "site:" + site))
                .andExpect(status().isOk()).andExpect(content().string(containsString("data-company-mode=\"people\"")))
                .andExpect(content().string(containsString(companyMap + "PEOPLE")))
                .andExpect(content().string(containsString("id=\"scheme-source\"")))
                .andExpect(content().string(containsString("context=site%3A" + site)));
        mvc.perform(get(companyMap + "STRUCTURE")).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.diagram.blocks[1].source").value(org.hamcrest.Matchers.startsWith("legal:")));

        String people = """
                {"version":0,"diagram":{"blocks":[
                  {"id":"1","kind":"person","title":"Контакт проекта","detail":"Согласует","group":"",
                   "unit":"","manualUnit":"","x":30,"y":40,"source":"contact:%d"}],"links":[]}}
                """.formatted(contact);
        mvc.perform(put(companyMap + "PEOPLE").param("context", "site:" + site).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(people))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        mvc.perform(put(companyMap + "PEOPLE").param("context", "site:" + site).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(people))
                .andExpect(status().isConflict());
        mvc.perform(get(companyMap + "PEOPLE").param("context", "site:" + site))
                .andExpect(status().isOk()).andExpect(jsonPath("$.diagram.blocks[0].title").value("Контакт проекта"));
        mvc.perform(get(companyMap + "PEOPLE")).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.diagram.blocks[0].title").value("Тестовый контакт"));
        mvc.perform(put(companyMap + "STRUCTURE").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(people.replace("contact:" + contact, "legal:" + foreignLegal).replace("person", "organization")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/crm/companies/{id}/maps/PEOPLE", other)).andExpect(status().isNotFound());
        mvc.perform(put("/crm/companies/{id}/maps/PEOPLE", other).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(people))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithUserDetails("sales")
    void structureBlocksMayHaveNoTypeOrTitleButPeopleNeedAName() throws Exception {
        long id = company("Северный Контур (демо)");
        String maps = "/crm/companies/" + id + "/maps/";
        // Блок без типа и без названия, группа без названия и связь без подписи (комментарий №3 из выгрузки 09.12).
        String structure = """
                {"version":0,"diagram":{"blocks":[
                  {"id":"1","kind":"","title":"","detail":"","group":"","unit":"","manualUnit":"","x":30,"y":40},
                  {"id":"2","kind":"group","title":"","detail":"","group":"","unit":"","manualUnit":"","x":30,"y":240},
                  {"id":"3","kind":"","title":"СФО","detail":"","group":"2","unit":"","manualUnit":"","x":50,"y":300}],
                  "links":[{"id":"4","from":"1","to":"2","label":""}]}}
                """;
        mvc.perform(put(maps + "STRUCTURE").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(structure))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        mvc.perform(get(maps + "STRUCTURE")).andExpect(status().isOk())
                .andExpect(jsonPath("$.diagram.blocks[0].kind").value(""))
                .andExpect(jsonPath("$.diagram.blocks[0].title").value(""))
                .andExpect(jsonPath("$.diagram.links[0].to").value("2"));
        mvc.perform(put(maps + "STRUCTURE").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(structure.replace("\"version\":0", "\"version\":1").replace("\"kind\":\"\",\"title\":\"\"",
                                "\"kind\":\"unknown\",\"title\":\"\"")))
                .andExpect(status().isBadRequest());
        String nameless = """
                {"version":0,"diagram":{"blocks":[
                  {"id":"1","kind":"person","title":" ","detail":"","group":"","unit":"","manualUnit":"","x":30,"y":40}],
                  "links":[]}}
                """;
        mvc.perform(put(maps + "PEOPLE").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(nameless))
                .andExpect(status().isBadRequest());
    }

    /**
     * U-03 ("Нестле Россия"): площадки, нарисованные на схеме "Структура" без карточки площадки, не попадают
     * в список "Филиалы и площадки" обзора. Обзор не должен молча писать "не добавлены": он называет такие блоки
     * и ведет на схему. Модель данных не меняется.
     */
    @Test
    @WithUserDetails("sales")
    void overviewExplainsSitesThatExistOnlyOnTheStructureScheme() throws Exception {
        long id = company("Северный Контур (демо)");
        String structure = """
                {"version":0,"diagram":{"blocks":[
                  {"id":"1","kind":"head","title":"Головная","detail":"","group":"","unit":"","manualUnit":"","x":30,"y":40},
                  {"id":"2","kind":"group","title":"ЦФО","detail":"","group":"","unit":"","manualUnit":"","x":30,"y":240},
                  {"id":"3","kind":"site","title":"Калужская область","detail":"","group":"2","unit":"","manualUnit":"","x":50,"y":300},
                  {"id":"4","kind":"office","title":"г. Воронеж","detail":"","group":"2","unit":"","manualUnit":"","x":50,"y":420}],
                  "links":[]}}
                """;
        mvc.perform(put("/crm/companies/" + id + "/maps/STRUCTURE").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(structure))
                .andExpect(status().isOk());
        mvc.perform(get("/crm/companies/{id}", id))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Филиалы и площадки пока не добавлены."))))
                .andExpect(content().string(containsString("(2): Калужская область, г. Воронеж")))
                .andExpect(content().string(containsString("tab=structure")));
        // поиск без совпадений - одно состояние "nomatch", без "пустой базы" и "фильтров"
        mvc.perform(get("/crm/companies").param("q", "zzqqxx"))
                .andExpect(content().string(containsString("data-empty=\"nomatch\"")))
                .andExpect(content().string(not(containsString("data-empty=\"base\""))))
                .andExpect(content().string(not(containsString("data-empty=\"filter\""))));
    }

    @Test
    @WithUserDetails("sales")
    void structureShowsOnlyAccessibleDealsEvenOnTheSameSite() throws Exception {
        long id = company("Северный Контур (демо)");
        long site = db.queryForObject("select min(id) from crm_site where company_id = ?", Long.class, id);
        long own = db.queryForObject("select id from crm_deal where legacy_number = 'DEMO-1042'", Long.class);
        long other = db.queryForObject("select id from crm_deal where legacy_number = 'DEMO-1043'", Long.class);
        db.update("update crm_deal set company_id = ?, site_id = ? where id in (?, ?)", id, site, own, other);
        String maps = "/crm/companies/" + id + "/maps/";
        mvc.perform(get(maps + "STRUCTURE")).andExpect(status().isOk())
                .andExpect(jsonPath("$.deals.length()").value(1))
                .andExpect(jsonPath("$.deals[0].id").value((int) own))
                .andExpect(jsonPath("$.deals[0].siteId").value((int) site));
        mvc.perform(get(maps + "PEOPLE").param("context", "deal:" + own)).andExpect(status().isOk())
                .andExpect(jsonPath("$.diagram.blocks[0].title").value("Тестовый контакт"));
        mvc.perform(get(maps + "PEOPLE").param("context", "deal:" + other)).andExpect(status().isNotFound());
    }

    @Test
    @WithUserDetails("sales")
    void innIsValidatedWarnsAboutDuplicatesAndRanksFirstInSearch() throws Exception {
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Неверный ИНН").param("inn", "12345"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ИНН - это 10 цифр для организации или 12 цифр для ИП.")));
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Буквы в ИНН").param("inn", "12345678ab"))
                .andExpect(status().isOk());
        assertEquals(0, db.queryForObject("select count(*) from crm_company where name in ('Неверный ИНН', 'Буквы в ИНН')", Integer.class));

        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Альфа 7701234567").param("inn", ""))
                .andExpect(status().is3xxRedirection());
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Бета Связь").param("inn", "7701 234 567"))
                .andExpect(status().is3xxRedirection());
        long beta = company("Бета Связь");
        assertEquals("7701234567", db.queryForObject("select inn from crm_company where id = ?", String.class, beta));
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "ИП Гамма").param("inn", "770123456789"))
                .andExpect(status().is3xxRedirection());

        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Бета Связь Восток").param("inn", "7701234567"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("уже есть компания с таким ИНН")))
                .andExpect(content().string(containsString("href=\"/crm/companies/" + beta + "\"")))
                .andExpect(content().string(containsString("name=\"confirmInn\"")));
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Бета Связь Восток").param("inn", "7701234567")
                        .param("confirmInn", "true"))
                .andExpect(status().is3xxRedirection());
        // ИНН юрлица чужой компании тоже дает предупреждение, но без ссылки на недоступную карточку.
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Совсем другая").param("inn", "0000000002"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("уже есть компания с таким ИНН")))
                .andExpect(content().string(not(containsString("Орион Проект"))));

        String html = mvc.perform(get("/crm/companies").param("q", "7701234567"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        int exact = html.indexOf("Бета Связь<");
        int byName = html.indexOf("Альфа 7701234567");
        assertTrue(exact > 0 && byName > 0 && exact < byName, "точное совпадение ИНН должно быть выше совпадения в названии");
        mvc.perform(get("/crm/companies").param("q", "77012345"))
                .andExpect(content().string(containsString("ИП Гамма")));
        mvc.perform(get("/crm/companies/{id}", beta)).andExpect(content().string(containsString("7701234567")));

        mvc.perform(post("/crm/companies/{id}/edit", beta).with(csrf()).param("version", "0")
                        .param("name", "Бета Связь").param("inn", ""))
                .andExpect(status().is3xxRedirection());
        assertEquals(1, db.queryForObject("""
                select count(*) from audit_log where entity_type = 'CRM_COMPANY' and entity_id = ? and field = 'inn'
                """, Integer.class, beta));
    }

    @Test
    @WithUserDetails("sales")
    void managerPicksDictionaryValuesButCannotInventNewOnes() throws Exception {
        mvc.perform(get("/crm/companies/new")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<select id=\"industry\" name=\"industry\">")))
                .andExpect(content().string(containsString("<option value=\"Промышленность\">")))
                .andExpect(content().string(not(containsString("datalist"))));
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Новая отрасль").param("industry", "Космос"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Выберите отрасль из списка")));
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Своя компания")
                        .param("industry", "телеком").param("channel", "прямой"))
                .andExpect(status().is3xxRedirection());
        assertEquals("Телеком/Прямой", db.queryForObject(
                "select industry || '/' || channel from crm_company where name = 'Своя компания'", String.class));
        assertEquals(0, db.queryForObject("select count(*) from crm_dictionary where label = 'Космос'", Integer.class));

        // Значение вне справочника, которое уже стоит в карточке, можно оставить при правке.
        long id = company("Северный Контур (демо)");
        db.update("update crm_company set channel = 'Старый канал' where id = ?", id);
        mvc.perform(get("/crm/companies/{id}/edit", id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("<option value=\"Старый канал\" selected=\"selected\">")));
        mvc.perform(post("/crm/companies/{id}/edit", id).with(csrf()).param("version", "0")
                        .param("name", "Северный Контур (демо)").param("channel", "Старый канал"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    @WithUserDetails("head")
    void headAddsNewDictionaryValueFromTheForm() throws Exception {
        mvc.perform(get("/crm/companies/new")).andExpect(status().isOk())
                .andExpect(content().string(containsString("list=\"industry-values\"")))
                .andExpect(content().string(containsString("добавится в справочник")));
        mvc.perform(post("/crm/companies").with(csrf()).param("name", "Космическая компания")
                        .param("industry", "Космос").param("category", "заказчик"))
                .andExpect(status().is3xxRedirection());
        assertEquals("Космос", db.queryForObject(
                "select label from crm_dictionary where kind = 'INDUSTRY' and value_key = 'космос'", String.class));
        assertEquals("Заказчик", db.queryForObject(
                "select category from crm_company where name = 'Космическая компания'", String.class));
        mvc.perform(get("/crm/companies")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<option value=\"Космос\">")));
    }

    @Test
    @WithUserDetails("sales")
    void peopleMapShowsContactsFromTheCardWithEmailAndPhone() throws Exception {
        long id = company("Северный Контур (демо)");
        long contact = db.queryForObject("select id from crm_contact where company_id = ?", Long.class, id);
        String map = "/crm/companies/" + id + "/maps/PEOPLE";
        mvc.perform(get(map)).andExpect(status().isOk())
                .andExpect(jsonPath("$.diagram.blocks[0].email").value("contact@example.test"))
                .andExpect(jsonPath("$.sources[0].email").value("contact@example.test"));
        String saved = """
                {"version":0,"diagram":{"blocks":[
                  {"id":"1","kind":"person","title":"Контакт проекта","detail":"","group":"","unit":"","manualUnit":"",
                   "x":30,"y":40,"source":"contact:%d","email":"old@example.test"},
                  {"id":"2","kind":"person","title":"Внешний консультант","detail":"","group":"","unit":"","manualUnit":"",
                   "x":340,"y":40,"email":"consultant@example.test","phone":"+7 900 000-00-00"}],"links":[]}}
                """.formatted(contact);
        mvc.perform(put(map).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(saved))
                .andExpect(status().isOk());
        mvc.perform(put(map).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(saved.replace("\"version\":0", "\"version\":1").replace("consultant@example.test", "не почта")))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/crm/companies/{id}/contacts", id).with(csrf()).param("name", "Новый ЛПР")
                        .param("position", "Директор").param("email", "lpr@example.test").param("phone", "+70000000001"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get(map)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.diagram.blocks.length()").value(3))
                .andExpect(jsonPath("$.diagram.blocks[0].email").value("contact@example.test"))
                .andExpect(jsonPath("$.diagram.blocks[1].phone").value("+7 900 000-00-00"))
                .andExpect(jsonPath("$.diagram.blocks[2].id").value("3"))
                .andExpect(jsonPath("$.diagram.blocks[2].title").value("Новый ЛПР"))
                .andExpect(jsonPath("$.diagram.blocks[2].email").value("lpr@example.test"))
                .andExpect(jsonPath("$.diagram.blocks[2].phone").value("+70000000001"));
        mvc.perform(get("/crm/companies/{id}", id).param("tab", "people").param("edit", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"scheme-contact-email\"")))
                .andExpect(content().string(containsString("id=\"scheme-contact-phone\"")));
    }

    @Test
    void directoryUserWithSalesOrHeadRoleJoinsDefaultTeamOnFirstVisit() throws Exception {
        User manager = new User("ldap-sales", "Менеджер из каталога", "ldap-sales@example.test");
        manager.getRoles().add(Role.SALES);
        manager = users.saveAndFlush(manager);
        User head = new User("ldap-head", "Руководитель из каталога", "ldap-head@example.test");
        head.getRoles().add(Role.HEAD);
        head = users.saveAndFlush(head);

        mvc.perform(get("/").with(SecurityMockMvcRequestPostProcessors.user(new HubUserDetails(manager))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("href=\"/crm\"")));
        mvc.perform(get("/crm/companies").with(SecurityMockMvcRequestPostProcessors.user(new HubUserDetails(manager))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Северный Контур (демо)"))));
        mvc.perform(get("/crm/companies").with(SecurityMockMvcRequestPostProcessors.user(new HubUserDetails(head)))).andExpect(status().isOk());
        assertEquals("sales:false", member(manager.getId()));
        assertEquals("sales:true", member(head.getId()));

        head.getRoles().remove(Role.HEAD);
        head.getRoles().add(Role.SALES);
        head = users.saveAndFlush(head);
        mvc.perform(get("/crm/companies").with(SecurityMockMvcRequestPostProcessors.user(new HubUserDetails(head)))).andExpect(status().isOk());
        assertEquals("sales:false", member(head.getId()));
    }

    private String member(long userId) {
        return db.queryForObject("select team_code || ':' || case when is_lead then 'true' else 'false' end from crm_member where user_id = ?", String.class, userId);
    }

    private long company(String name) {
        return db.queryForObject("select id from crm_company where name = ?", Long.class, name);
    }

    private String user(String login) {
        return db.queryForObject("select id from app_user where login = ?", Long.class, login).toString();
    }
}
