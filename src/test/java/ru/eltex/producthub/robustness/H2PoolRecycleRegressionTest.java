package ru.eltex.producthub.robustness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.zaxxer.hikari.HikariDataSource;

/**
 * Регресс на баг 09.12.2026: на H2 2.4.240 через ~30 минут работы сохранение схем ("Структура", "Люди") и площадок
 * падало с "Check constraint invalid" / "The database has been closed". Причина: пул (Hikari) закрывает старое
 * соединение, которым Flyway создавал таблицы, и H2 2.4.240 после этого ломает CHECK-ограничения.
 * Тест не ждет 30 минут, а сразу заменяет все соединения пула и повторяет действия пользователя.
 * Проверено: с -Dh2.version=2.4.240 тест падает, с 2.3.232 проходит.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:robustness-pool;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
class H2PoolRecycleRegressionTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Autowired
    DataSource dataSource;

    @Autowired
    UserDetailsService users;

    @Test
    void schemesAndSitesStillSaveAfterPoolReplacedAllConnections() throws Exception {
        recycleAllPoolConnections();
        var sales = user(users.loadUserByUsername("sales"));
        long company = db.queryForObject("select id from crm_company where name = ?", Long.class, "Северный Контур (демо)");
        int sitesBefore = db.queryForObject("select count(*) from crm_site where company_id = ?", Integer.class, company);

        // Площадка (таблица crm_site с CHECK на вид площадки)
        mvc.perform(post("/crm/companies/{id}/sites", company).with(sales).with(csrf())
                        .param("kind", "BRANCH").param("name", "Площадка после смены соединений").param("city", "Томск"))
                .andExpect(status().is3xxRedirection());
        assertEquals(sitesBefore + 1, db.queryForObject("select count(*) from crm_site where company_id = ?", Integer.class, company));

        // Схема "Структура" и "Люди" (таблица crm_company_map с CHECK на вид карты)
        String diagram = """
                {"version":%d,"diagram":{"blocks":[
                  {"id":"1","kind":"%s","title":"Головной офис","detail":"","group":"","unit":"","manualUnit":"","x":10,"y":20}],
                 "links":[]}}
                """;
        long structureVersion = mapVersion(company, "STRUCTURE");
        mvc.perform(put("/crm/companies/{id}/maps/STRUCTURE", company).with(sales).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(diagram.formatted(structureVersion, "head")))
                .andExpect(status().isOk());
        long peopleVersion = mapVersion(company, "PEOPLE");
        mvc.perform(put("/crm/companies/{id}/maps/PEOPLE", company).with(sales).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(diagram.formatted(peopleVersion, "person")))
                .andExpect(status().isOk());

        // Еще раз сменить соединения посреди работы и повторить: ошибка проявлялась и при повторных сохранениях
        recycleAllPoolConnections();
        mvc.perform(post("/crm/companies/{id}/sites", company).with(sales).with(csrf())
                        .param("kind", "SITE").param("name", "Вторая площадка"))
                .andExpect(status().is3xxRedirection());
        assertEquals(sitesBefore + 2, db.queryForObject("select count(*) from crm_site where company_id = ?", Integer.class, company));
    }

    private long mapVersion(long company, String kind) {
        Long v = db.query("select version from crm_company_map where company_id = ? and map_kind = ? and context_key = 'company'",
                rs -> rs.next() ? rs.getLong(1) : null, company, kind);
        return v == null ? 0 : v;
    }

    /** То, что пул делает сам через max-lifetime (30 минут): закрыть все старые соединения и открыть новые. */
    private void recycleAllPoolConnections() throws Exception {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        hikari.getHikariPoolMXBean().softEvictConnections();
        Instant until = Instant.now().plus(Duration.ofSeconds(10));
        while (hikari.getHikariPoolMXBean().getTotalConnections() > 0 && Instant.now().isBefore(until)) {
            Thread.sleep(50);
        }
        try (Connection c = dataSource.getConnection()) {
            c.createStatement().execute("select 1");
        }
    }
}
