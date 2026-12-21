package ru.eltex.producthub.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import ru.eltex.producthub.importer.SeedImportService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.sku.service.CompletenessCalculator.Part;
import ru.eltex.producthub.sku.service.SkuService;

/** U-02 и U-06: маркеры жизненного цикла, пояснение заполненности, различимые пустые состояния списков. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
class EmptyStatesAndLifecycleWebTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    SeedImportService importer;
    @Autowired
    SkuService skus;
    @Autowired
    UserDetailsService users;
    @Autowired
    org.springframework.jdbc.core.JdbcTemplate db;

    @BeforeEach
    void seed() {
        importer.execute("test");
    }

    @Test
    @WithUserDetails("sales")
    void queryWithoutMatchesIsNotCalledAFilterProblem() throws Exception {
        mvc.perform(get("/catalog").param("q", "zzqqxx"))
                .andExpect(content().string(containsString("data-empty=\"nomatch\"")))
                .andExpect(content().string(containsString("По этому запросу ничего не найдено")))
                .andExpect(content().string(not(containsString("Измените фильтры"))))
                // ровно одно состояние: не "фильтры" и не "пустая база"
                .andExpect(content().string(not(containsString("data-empty=\"filter\""))))
                .andExpect(content().string(not(containsString("data-empty=\"base\""))));
        mvc.perform(get("/artifacts").param("q", "zzqqxx"))
                .andExpect(content().string(containsString("data-empty=\"nomatch\"")));
        mvc.perform(get("/firmware").param("q", "zzqqxx"))
                .andExpect(content().string(containsString("data-empty=\"nomatch\"")));
    }

    @Test
    @WithUserDetails("sales")
    void filtersThatCutEverythingOfferReset() throws Exception {
        mvc.perform(get("/catalog").param("tag", "999999999"))
                .andExpect(content().string(containsString("data-empty=\"filter\"")))
                .andExpect(content().string(containsString("Сбросить фильтры")))
                .andExpect(content().string(not(containsString("data-empty=\"nomatch\""))))
                .andExpect(content().string(not(containsString("data-empty=\"base\""))));
        mvc.perform(get("/artifacts").param("tag", "999999999"))
                .andExpect(content().string(containsString("data-empty=\"filter\"")));
    }

    @Test
    @WithUserDetails("sales")
    void lifecycleShowsCurrentStatusSeparatelyFromNextMilestone() throws Exception {
        // WEP-550K - "Новинка": GA пройден, текущий статус между GA и анонсом EOL, анонс EOL - следующий этап, а не текущий
        String html = mvc.perform(get("/sku/WEP-550K")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String timeline = html.substring(html.indexOf("<ol class=\"timeline\""), html.indexOf("</ol>", html.indexOf("<ol class=\"timeline\"")));
        int ga = timeline.indexOf("Запуск");
        int now = timeline.indexOf("class=\"tl current\"");
        int eol = timeline.indexOf("Анонс EOL");
        assertThat(ga).isPositive();
        assertThat(now).isGreaterThan(ga).isLessThan(eol);
        assertThat(timeline).doesNotContain("tl now");
        Matcher next = Pattern.compile("class=\"tl next\">\\s*<b>([^<]+)</b>").matcher(timeline);
        assertThat(next.find()).isTrue();
        assertThat(next.group(1)).isEqualTo("Анонс EOL");
        assertThat(timeline).contains("следующий этап");
    }

    @Test
    @WithUserDetails("sales")
    void completenessIsExplainedByWeightedParts() throws Exception {
        HubUserDetails sales = (HubUserDetails) users.loadUserByUsername("sales");
        var card = skus.loadCard("WEP-550K", sales);
        var parts = skus.completenessParts(card.sku().getId(), sales);
        double sum = parts.stream().mapToDouble(p -> p.weight() * p.share()).sum();
        int total = parts.stream().mapToInt(Part::weight).sum();
        assertThat((int) Math.round(100 * sum / total)).isEqualTo(card.sku().getCompleteness());
        mvc.perform(get("/skus/{id}/completeness", card.sku().getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Идентификация")))
                .andExpect(content().string(containsString("Жизненный цикл")))
                .andExpect(content().string(containsString("Итог - среднее")));
        mvc.perform(get("/sku/WEP-550K")).andExpect(content().string(containsString("Как считается")));
    }

    /** U-01 на непустом каталоге (seed): среднее - число "N% по M SKU", а не "нет данных". */
    @Test
    @WithUserDetails("head")
    void dashboardAverageOnSeededCatalog() throws Exception {
        long all = db.queryForObject("select count(*) from sku where deleted = false", Long.class);
        assertThat(all).isGreaterThan(100);
        mvc.perform(get("/dashboard/widgets/completeness"))
                .andExpect(content().string(containsString("по " + all + " SKU")))
                .andExpect(content().string(not(containsString("нет данных"))));
        mvc.perform(get("/dashboard/widgets/lifecycle"))
                .andExpect(content().string(containsString("dash-bars")));
    }
}
