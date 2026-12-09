package ru.eltex.producthub.robustness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Найдено браузерным тестом 09.12.2026: после создания SKU с кириллицей в артикуле браузер показывал пустую страницу
 * (адрес перехода не был закодирован), а с #, ? или % - "Страница не найдена", хотя SKU уже создан.
 */
@SpringBootTest(properties = {RobustnessSupport.ISOLATED_DB, "producthub.crm.demo=true"})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Import(RobustnessFixtures.class)
class SkuCreateRedirectTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Autowired
    UserDetailsService users;

    @ParameterizedTest
    @ValueSource(strings = {"ТЕСТ-КИРИЛЛИЦА", "T-SPACE SYNC", "T#1", "T?2", "T&4", "T<5>", "T\"6", "T/7"})
    void afterCreateBrowserLandsOnTheNewCard(String model) throws Exception {
        var product = user(users.loadUserByUsername("product"));
        Long line = db.queryForObject("select min(id) from product_line", Long.class);
        Long owner = db.queryForObject("select id from app_user where login = 'product'", Long.class);
        String location = mvc.perform(post("/skus").with(product).with(csrf()).param("model", model).param("lineId", line.toString())
                        .param("category", "Wi-Fi").param("ownerId", owner.toString()).param("lifecycleStatus", "NEW"))
                .andReturn().getResponse().getRedirectedUrl();
        assertTrue(location != null && location.startsWith("/sku/"), "нет перехода на карточку: " + location);
        assertTrue(location.chars().allMatch(c -> c < 128), "адрес перехода должен быть закодирован: " + location);
        // Браузер раскодирует адрес так же, как сервер: путь должен привести к той же карточке
        String path = URI.create(location).getRawPath();
        assertEquals(location, path, "в адресе не должно быть ? или # без кодирования");
        int status = mvc.perform(get(URI.create(location)).with(product)).andReturn().getResponse().getStatus();
        assertEquals(200, status, "карточка нового SKU " + model + " по адресу " + location);
    }
}
