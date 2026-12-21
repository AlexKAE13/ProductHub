package ru.eltex.producthub.crm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.search.service.SearchService;
import ru.eltex.producthub.search.service.SearchService.Group;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.HubUserDetailsService;

/** Компании CRM в общем поиске шапки: название, ИНН, права по членству и назначениям, внешний контур. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:crm-hub-search;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@ActiveProfiles({"dev", "test"})
@Transactional
class CrmCompanyHubSearchTest {

    @Autowired
    SearchService search;
    @Autowired
    HubUserDetailsService users;
    @Autowired
    JdbcTemplate db;

    private Group companies(String q, String login, boolean internal) {
        HubUserDetails user = users.loadUserByUsername(login);
        return search.suggest(q, internal, user).groups().stream().filter(g -> g.type().equals(SearchService.COMPANY))
                .findFirst().orElse(new Group(SearchService.COMPANY, 0, List.of()));
    }

    @Test
    void managerFindsOwnCompanyByNameAndInnButNotSomeoneElses() {
        db.update("update crm_company set inn = '5501234567' where name = 'Северный Контур (демо)'");
        db.update("update crm_company set inn = '7701234567' where name = 'Орион Проект (демо)'");
        assertEquals("Северный Контур (демо)", companies("северный", "sales", true).hits().get(0).title());
        Group byInn = companies("5501234567", "sales", true);
        assertEquals(1, byInn.total());
        assertTrue(byInn.hits().get(0).sub().contains("5501234567"));
        assertTrue(byInn.hits().get(0).url().startsWith("/crm/companies/"));
        assertEquals(0, companies("7701234567", "sales", true).total(), "чужая компания по ИНН");
        assertEquals(0, companies("Орион", "sales", true).total(), "чужая компания по названию");
    }

    @Test
    void innOfLegalEntityIsFoundAndHeadSeesAllCompanies() {
        Group g = companies("0000000002", "head", true);
        assertEquals(1, g.total());
        assertEquals("Орион Проект (демо)", g.hits().get(0).title());
        assertEquals(2, companies("(демо)", "head", true).total());
    }

    @Test
    void userWithoutCrmAndExternalContourSeeNoCompanies() {
        assertEquals(0, companies("Северный", "service", true).total(), "роль без доступа к CRM");
        assertEquals(0, companies("Северный", "head", false).total(), "внешний контур");
        assertEquals(0, search.page("Северный", SearchService.COMPANY, 0, true, users.loadUserByUsername("service")).total());
    }

    @Test
    void archivedCompanyIsNotShown() {
        db.update("update crm_company set archived = true where name = 'Орион Проект (демо)'");
        assertEquals(0, companies("Орион", "head", true).total());
    }

    @Test
    void searchFitsIntoHundredMillis() {
        companies("северный", "head", true);
        long start = System.nanoTime();
        companies("0000000001", "head", true);
        assertTrue((System.nanoTime() - start) / 1_000_000 < 100);
    }
}
