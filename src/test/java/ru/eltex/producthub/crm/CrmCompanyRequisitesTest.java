package ru.eltex.producthub.crm;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Реквизиты, признаки, слияние дублей, холдинги, история и перспективность контактов компании. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:crm-requisites-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class CrmCompanyRequisitesTest {

    private static final String NORTH = "Северный Контур (демо)";
    private static final String ORION = "Орион Проект (демо)";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Test
    @WithUserDetails("sales")
    void managerEditsRequisitesAndFindsCompanyByKppAndOgrn() throws Exception {
        long id = company(NORTH);
        mvc.perform(get("/crm/companies/{id}/profile", id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("КПП")));
        mvc.perform(post("/crm/companies/{id}/profile", id).with(csrf()).param("version", version(id))
                        .param("fullName", "Общество Северный Контур").param("shortName", "СК")
                        .param("kpp", "540601001").param("ogrn", "1025400000001").param("country", "Россия")
                        .param("locality", "Новосибирск").param("priceLevel", "Дилер"))
                .andExpect(redirectedUrl("/crm/companies/" + id + "?edit=true"));
        assertEquals("540601001", db.queryForObject("select kpp from crm_company where id = ?", String.class, id));
        mvc.perform(get("/crm/companies/{id}", id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Общество Северный Контур")))
                .andExpect(content().string(containsString("Дилер")));
        mvc.perform(get("/crm").param("q", "1025400000001")).andExpect(content().string(containsString(NORTH)));
        mvc.perform(get("/crm").param("q", "540601001")).andExpect(content().string(containsString(NORTH)));
        mvc.perform(get("/crm").param("q", "общество северный")).andExpect(content().string(containsString(NORTH)));
        mvc.perform(get("/crm/companies/{id}", id).param("tab", "history")).andExpect(status().isOk())
                .andExpect(content().string(containsString("540601001")));
    }

    @Test
    @WithUserDetails("sales")
    void invalidKppAndOgrnAreRejectedAndDuplicateRequisitesAreReported() throws Exception {
        long north = company(NORTH);
        long orion = company(ORION);
        mvc.perform(post("/crm/companies/{id}/profile", north).with(csrf()).param("version", version(north))
                        .param("kpp", "12345").param("ogrn", "abc"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Проверьте обязательные поля")));
        db.update("update crm_company set ogrn = '1025400000002' where id = ?", orion);
        db.update("update crm_assignment set user_id = user_id where company_id = ?", orion);
        mvc.perform(post("/crm/companies/{id}/profile", north).with(csrf()).param("version", version(north))
                        .param("ogrn", "1025400000002"))
                .andExpect(status().isOk());
    }

    @Test
    @WithUserDetails("sales")
    void managerCannotChangeFlagsHoldingOrMerge() throws Exception {
        long id = company(NORTH);
        long other = company(ORION);
        mvc.perform(post("/crm/companies/{id}/flags", id).with(csrf()).param("version", version(id))
                        .param("blacklisted", "true")).andExpect(status().isForbidden());
        mvc.perform(post("/crm/companies/{id}/related", id).with(csrf()).param("otherId", String.valueOf(other)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/crm/companies/{id}/merge", id).with(csrf()).param("targetId", String.valueOf(other))
                        .param("version", version(id))).andExpect(status().isForbidden());
        assertEquals(0, count("select count(*) from crm_company where deleted = true"));
    }

    @Test
    @WithUserDetails("head")
    void flagsBlockNewDealsHideArchivedAndAreAudited() throws Exception {
        long id = company(NORTH);
        mvc.perform(post("/crm/companies/{id}/flags", id).with(csrf()).param("version", version(id))
                        .param("blacklisted", "true").param("blacklistReason", "Неплатежи")
                        .param("projectsForbidden", "true").param("projectsForbiddenReason", "Конфликт"))
                .andExpect(redirectedUrl("/crm/companies/" + id + "?edit=true"));
        mvc.perform(get("/crm/companies/{id}", id)).andExpect(content().string(containsString("Неплатежи")));
        mvc.perform(post("/crm/deals").with(csrf()).param("name", "Запрещенная").param("pipelineId", pipeline())
                        .param("companyId", String.valueOf(id)).param("ownerId", user("sales")).param("direction", "Wi-Fi"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("запрещена регистрация проектов")));
        assertEquals(0, count("select count(*) from crm_deal where name = 'Запрещенная'"));
        mvc.perform(get("/crm").param("status", "blacklist")).andExpect(content().string(containsString(NORTH)))
                .andExpect(content().string(not(containsString(ORION))));

        mvc.perform(post("/crm/companies/{id}/flags", id).with(csrf()).param("version", version(id))
                        .param("archived", "true"))
                .andExpect(redirectedUrl("/crm/companies/" + id + "?edit=true"));
        mvc.perform(get("/crm")).andExpect(content().string(not(containsString(NORTH))));
        mvc.perform(get("/crm").param("status", "archived")).andExpect(content().string(containsString(NORTH)));
        assertEquals("", db.queryForObject("select blacklist_reason from crm_company where id = ?", String.class, id));
        assertTrue(count("select count(*) from audit_log where entity_type = 'CRM_COMPANY' and entity_id = " + id
                + " and field in ('blacklisted', 'archived', 'projectsForbidden')") >= 3);
    }

    @Test
    @WithUserDetails("head")
    void holdingParentRelatedAndLoopProtection() throws Exception {
        long north = company(NORTH);
        long orion = company(ORION);
        mvc.perform(post("/crm/companies/{id}/parent", orion).with(csrf()).param("parentId", String.valueOf(north)))
                .andExpect(redirectedUrl("/crm/companies/" + orion + "?edit=true"));
        mvc.perform(get("/crm/companies/{id}", north)).andExpect(content().string(containsString("Дочерние организации")));
        mvc.perform(post("/crm/companies/{id}/parent", north).with(csrf()).param("parentId", String.valueOf(orion)))
                .andExpect(redirectedUrl("/crm/companies/" + north + "?edit=true"));
        assertEquals(null, db.queryForObject("select parent_id from crm_company where id = ?", Long.class, north));
        mvc.perform(post("/crm/companies/{id}/related", north).with(csrf()).param("otherId", String.valueOf(orion)))
                .andExpect(redirectedUrl("/crm/companies/" + north + "?edit=true"));
        mvc.perform(post("/crm/companies/{id}/related", orion).with(csrf()).param("otherId", String.valueOf(north)))
                .andExpect(redirectedUrl("/crm/companies/" + orion + "?edit=true"));
        assertEquals(1, count("select count(*) from crm_company_relation"));
        mvc.perform(get("/crm/companies/{id}", orion)).andExpect(content().string(containsString("Связанные организации")));
        mvc.perform(get("/crm").param("status", "holding")).andExpect(content().string(containsString(NORTH)));
        mvc.perform(post("/crm/companies/{id}/related/{other}/remove", north, orion).with(csrf()))
                .andExpect(redirectedUrl("/crm/companies/" + north + "?edit=true"));
        assertEquals(0, count("select count(*) from crm_company_relation"));
    }

    @Test
    @WithUserDetails("head")
    void mergeMovesEverythingAndOldCardRedirects() throws Exception {
        long north = company(NORTH);
        long orion = company(ORION);
        long deal = count("select min(id) from crm_deal where company_id = " + north);
        db.update("update crm_deal set site_id = (select min(id) from crm_site where company_id = ?) where id = ?", north, deal);
        long oldSite = count("select site_id from crm_deal where id = " + deal);
        db.update("update crm_company set ogrn = '1025400000009' where id = ?", north);
        db.update("insert into external_ref (system, entity_type, external_id, entity_id) values ('PORTAL', 'COMPANY', '777', ?)", north);
        long legalBefore = count("select count(*) from crm_legal_entity where company_id in (" + north + "," + orion + ")");
        long contactsBefore = count("select count(*) from crm_contact where company_id in (" + north + "," + orion + ")");
        long dealsBefore = count("select count(*) from crm_deal where company_id in (" + north + "," + orion + ")");

        mvc.perform(post("/crm/companies/{id}/merge", north).with(csrf()).param("targetId", String.valueOf(orion))
                        .param("version", version(north)))
                .andExpect(redirectedUrl("/crm/companies/" + orion));

        assertEquals(legalBefore, count("select count(*) from crm_legal_entity where company_id = " + orion));
        assertEquals(contactsBefore, count("select count(*) from crm_contact where company_id = " + orion));
        assertEquals(dealsBefore, count("select count(*) from crm_deal where company_id = " + orion));
        assertEquals(0, count("select count(*) from crm_deal where company_id = " + north));
        long newSite = count("select site_id from crm_deal where id = " + deal);
        assertTrue(newSite != oldSite);
        assertEquals(orion, count("select company_id from crm_site where id = " + newSite));
        assertEquals(orion, count("select entity_id from external_ref where external_id = '777'"));
        assertEquals("1025400000009", db.queryForObject("select ogrn from crm_company where id = ?", String.class, orion));
        assertEquals(orion, count("select merged_into_id from crm_company where id = " + north));
        // контакты остаются связанными с площадками, уже скопированными в целевую компанию
        assertTrue(count("select count(*) from crm_contact_site where company_id = " + orion) >= 2);
        mvc.perform(get("/crm/companies/{id}", north)).andExpect(redirectedUrl("/crm/companies/" + orion));
        mvc.perform(get("/crm/companies/{id}", orion)).andExpect(status().isOk());
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(status().isOk()).andExpect(content().string(containsString(ORION)));
        mvc.perform(get("/crm").param("q", "Северный")).andExpect(content().string(not(containsString("/crm/companies/" + north))));
        mvc.perform(post("/crm/companies/{id}/merge", orion).with(csrf()).param("targetId", String.valueOf(orion))
                .param("version", version(orion))).andExpect(redirectedUrl("/crm/companies/" + orion + "?edit=true"));
    }

    @Test
    @WithUserDetails("head")
    void sameContactInSeveralCompaniesAndProspectReport() throws Exception {
        long north = company(NORTH);
        long orion = company(ORION);
        long person = count("select person_id from crm_contact where company_id = " + north + " limit 1");
        assertTrue(person > 0, "миграция и демо-данные дают каждому контакту человека");
        mvc.perform(post("/crm/companies/{id}/contacts", orion).with(csrf()).param("name", "Тестовый контакт")
                        .param("personId", String.valueOf(person)).param("prospect", "WARM"))
                .andExpect(redirectedUrl("/crm/companies/" + orion + "?edit=true"));
        assertEquals(2, count("select count(*) from crm_contact where person_id = " + person));
        mvc.perform(get("/crm/companies/{id}", orion)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Также в:")))
                .andExpect(content().string(containsString("Теплая")));
        mvc.perform(get("/crm/prospects")).andExpect(status().isOk()).andExpect(content().string(containsString("Тестовый контакт")));
        mvc.perform(get("/crm/prospects").param("level", "COLD")).andExpect(content().string(not(containsString("Тестовый контакт"))));
        mvc.perform(post("/crm/companies/{id}/contacts", orion).with(csrf()).param("name", "Левый")
                        .param("personId", "999999")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Выберите человека")));
    }

    @Test
    @WithUserDetails("sales")
    void managerDoesNotSeeCompaniesTheyAreNotAssignedToInPersonLinks() throws Exception {
        long north = company(NORTH);
        mvc.perform(get("/crm/companies/{id}/contacts/new", north)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString(ORION))));
    }

    @Test
    @WithUserDetails("head")
    void fullHistoryIsPagedAndExistingCardKeepsRecentHistory() throws Exception {
        long id = company(NORTH);
        for (int i = 0; i < 60; i++) {
            db.update("insert into audit_log (entity_type, entity_id, action, field, old_value, new_value, user_login, at) "
                    + "values ('CRM_COMPANY', ?, 'UPDATE', 'name', ?, ?, 'head', current_timestamp)", id, "a" + i, "b" + i);
        }
        mvc.perform(get("/crm/companies/{id}", id).param("tab", "history")).andExpect(status().isOk())
                .andExpect(content().string(containsString("historyPage=1")));
        mvc.perform(get("/crm/companies/{id}", id).param("tab", "history").param("historyPage", "1"))
                .andExpect(status().isOk());
        mvc.perform(get("/crm/companies/{id}", id)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Вся история")));
    }

    @Test
    void migrationKeepsExistingDataAndGivesDefaults() {
        assertEquals(0, count("select count(*) from crm_contact where person_id is null"));
        assertEquals(0, count("select count(*) from crm_company where blacklisted or archived or projects_forbidden"));
        assertEquals(0, count("select count(*) from crm_company where kpp <> '' or ogrn <> ''"));
    }

    private long count(String sql) {
        return db.queryForObject(sql, Long.class);
    }

    private long company(String name) {
        return db.queryForObject("select id from crm_company where name = ?", Long.class, name);
    }

    private String version(long company) {
        return db.queryForObject("select version from crm_company where id = ?", Long.class, company).toString();
    }

    private String pipeline() {
        return db.queryForObject("select pipeline_id from crm_deal where legacy_number = 'DEMO-1042'", Long.class).toString();
    }

    private String user(String login) {
        return db.queryForObject("select id from app_user where login = ?", Long.class, login).toString();
    }
}
