package ru.eltex.producthub.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries.Money;
import ru.eltex.producthub.dashboard.service.Period;
import ru.eltex.producthub.dashboard.service.Period.Range;
import ru.eltex.producthub.dashboard.service.TrendWidgets;
import ru.eltex.producthub.security.HubUserDetails;

/** Периоды и тренды дашборда: границы периодов, пересчет в рубли, новые, продвинувшиеся и выигранные сделки, права. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:crm-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class DashboardTrendsTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate db;
    @Autowired
    UserDetailsService users;
    @Autowired
    TrendWidgets trends;

    private HubUserDetails hub(String login) {
        return (HubUserDetails) users.loadUserByUsername(login);
    }

    @Test
    void periodRangesCompareSameElapsedDays() {
        LocalDate wed = LocalDate.of(2026, 12, 16);
        Range week = Period.WEEK.range(wed);
        assertThat(week.current().from()).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(week.previous().from()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(week.previous().to()).isEqualTo(LocalDate.of(2026, 12, 9));
        Range month = Period.MONTH.range(LocalDate.of(2026, 3, 31));
        assertThat(month.previous().from()).isEqualTo(LocalDate.of(2026, 2, 1));
        assertThat(month.previous().to()).isEqualTo(LocalDate.of(2026, 2, 28));
        Range quarter = Period.QUARTER.range(LocalDate.of(2026, 5, 10));
        assertThat(quarter.current().from()).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(quarter.previous().from()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(Period.parse("garbage")).isEqualTo(Period.MONTH);
        assertThat(Period.parse("week")).isEqualTo(Period.WEEK);
    }

    @Test
    void dollarsAreConvertedByConfiguredRate() {
        BigDecimal rub = trends.rub(List.of(new Money("RUB", new BigDecimal("1000")), new Money("USD", new BigDecimal("10")),
                new Money("EUR", new BigDecimal("500"))));
        assertThat(rub).isEqualByComparingTo("1900");
    }

    @Test
    void newMovedAndWonDealsAreCountedInPeriod() {
        long head = db.queryForObject("select id from app_user where login = 'head'", Long.class);
        Scope scope = new Scope(head, db.queryForObject("select team_code from crm_member where user_id = ?", String.class, head), true);
        LocalDate today = LocalDate.now();
        TrendWidgetsView before = new TrendWidgetsView(trends, scope, today);
        long deal = db.queryForObject("select d.id from crm_deal d order by d.id limit 1", Long.class);
        db.update("update crm_deal set created_at = ?, deleted = false where id = ?", Timestamp.valueOf(LocalDateTime.now()), deal);
        db.update("insert into crm_deal_event (deal_id, kind, author, details, old_value, new_value) values (?, 'STAGE', 'head', '', 'A', 'B')", deal);
        db.update("insert into crm_deal_event (deal_id, kind, author, details, old_value, new_value) values (?, 'CLOSED', 'head', '', 'B', 'WON')", deal);
        db.update("update crm_deal set state = 'CLOSED', outcome = 'WON', amount = 100, currency = 'USD' where id = ?", deal);
        TrendWidgetsView after = new TrendWidgetsView(trends, scope, today);
        assertThat(after.won).isGreaterThan(before.won);
        assertThat(after.moves).isGreaterThan(before.moves);
        assertThat(after.created).isGreaterThanOrEqualTo(before.created);
    }

    @Test
    void trendWidgetsRespectScopeAndPeriodParameter() throws Exception {
        for (String id : TrendWidgets.IDS) {
            for (Period p : Period.values()) {
                mvc.perform(get("/dashboard/widgets/" + id).param("period", p.name()).with(user(hub("head"))))
                        .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(containsString("Нет доступа"))));
            }
        }
        mvc.perform(get("/dashboard/widgets/trend-summary").param("period", "WEEK").with(user(hub("sales"))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Новые сделки")));
        mvc.perform(get("/dashboard/widgets/trend-new").with(user(hub("rnd"))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Нет доступа")));
        mvc.perform(get("/dashboard").param("period", "QUARTER").with(user(hub("head"))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("period=QUARTER")))
                .andExpect(content().string(containsString("trend-summary")));
        mvc.perform(get("/dashboard").param("period", "bogus").with(user(hub("head"))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("period=MONTH")));
    }

    /** Числа за текущий месяц, чтобы сравнить до и после правки данных. */
    private static final class TrendWidgetsView {
        final long won;
        final long moves;
        final long created;

        TrendWidgetsView(TrendWidgets t, Scope scope, LocalDate today) {
            var data = t.totalsFor(scope, Period.MONTH, today);
            this.won = data[0];
            this.moves = data[1];
            this.created = data[2];
        }
    }
}
