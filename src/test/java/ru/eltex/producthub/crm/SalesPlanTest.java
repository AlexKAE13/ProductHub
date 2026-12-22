package ru.eltex.producthub.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.service.SalesPlanService;
import ru.eltex.producthub.crm.service.SalesPlanService.Forecast;
import ru.eltex.producthub.crm.service.SalesPlanService.Period;
import ru.eltex.producthub.security.HubUserDetails;

/** План и факт продаж: что идет в факт, курс доллара, права на план. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:crm-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class SalesPlanTest {

    private static final YearMonth MONTH = YearMonth.of(2031, 5);

    @Autowired
    SalesPlanService service;
    @Autowired
    JdbcTemplate db;
    @Autowired
    UserDetailsService users;
    @Autowired
    MockMvc mvc;

    private HubUserDetails user(String login) {
        return (HubUserDetails) users.loadUserByUsername(login);
    }

    private long dealOf(String login) {
        return db.queryForObject("select min(id) from crm_deal where owner_id = ? and deleted = false", Long.class, user(login).getId());
    }

    /** Закрывает сделку как выигранную с оплатой. */
    private void paid(long deal, String currency, String amount, String equipment, LocalDate manual, LocalDate from1c) {
        db.update("""
                update crm_deal set state = 'CLOSED', outcome = 'WON', currency = ?, amount = ?, equipment_amount = ?,
                paid_on = ?, paid_on_1c = ? where id = ?""", currency, new BigDecimal(amount),
                equipment == null ? null : new BigDecimal(equipment), manual, from1c, deal);
    }

    private BigDecimal fact(String login) {
        return service.report(user("head"), MONTH).sellers().stream().filter(l -> l.userId() == user(login).getId())
                .findFirst().orElseThrow().fact();
    }

    @Test
    void factCountsWholeDealInRublesAndDollarsAtFixedRate() {
        long a = dealOf("sales");
        paid(a, "USD", "1000", null, LocalDate.of(2031, 5, 10), null);
        assertThat(fact("sales")).isEqualByComparingTo("90000");
        paid(a, "RUB", "500000", "300000", LocalDate.of(2031, 5, 10), null);
        assertThat(fact("sales")).as("только оборудование").isEqualByComparingTo("300000");
        service.setUsdRate(user("head"), new BigDecimal("100"));
        paid(a, "USD", "1000", null, LocalDate.of(2031, 5, 10), null);
        assertThat(fact("sales")).as("курс из настройки").isEqualByComparingTo("100000");
    }

    @Test
    void dateFrom1cBeatsManualDateAndUnpaidOrLostDealsAreNotFact() {
        long a = dealOf("sales");
        paid(a, "RUB", "100", null, LocalDate.of(2031, 5, 10), LocalDate.of(2031, 6, 2));
        assertThat(fact("sales")).as("в 1С оплата в июне").isEqualByComparingTo("0");
        paid(a, "RUB", "100", null, LocalDate.of(2031, 6, 10), LocalDate.of(2031, 5, 30));
        assertThat(fact("sales")).as("1С важнее ручной даты").isEqualByComparingTo("100");
        db.update("update crm_deal set outcome = 'LOST', reason = 'x' where id = ?", a);
        assertThat(fact("sales")).isEqualByComparingTo("0");
        paid(a, "RUB", "100", null, null, null);
        assertThat(fact("sales")).as("без даты оплаты нет факта").isEqualByComparingTo("0");
        paid(a, "EUR", "100", null, LocalDate.of(2031, 5, 1), null);
        assertThat(fact("sales")).isEqualByComparingTo("0");
        assertThat(service.report(user("head"), MONTH).skipped()).isEqualTo(1);
    }

    @Test
    void departmentPlanIsSumOfSellersUnlessSetExplicitly() {
        var head = user("head");
        service.setPlan(head, user("sales").getId(), MONTH, new BigDecimal("1000"));
        assertThat(service.report(head, MONTH).department().plan()).isEqualByComparingTo("1000");
        assertThatThrownBy(() -> service.setPlan(head, head.getId(), MONTH, BigDecimal.ONE)).as("руководитель не менеджер")
                .isInstanceOf(ru.eltex.producthub.crm.service.CrmRuleException.class);
        service.setPlan(head, 0, MONTH, new BigDecimal("2000"));
        assertThat(service.report(head, MONTH).department().plan()).isEqualByComparingTo("2000");
        service.setPlan(head, 0, MONTH, null);
        assertThat(service.report(head, MONTH).department().plan()).isEqualByComparingTo("1000");
    }

    @Test
    void onlyHeadSetsPlanAndSellerSeesOnlyOwnLine() {
        assertThatThrownBy(() -> service.setPlan(user("sales"), user("sales").getId(), MONTH, BigDecimal.TEN))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.setUsdRate(user("sales"), BigDecimal.TEN)).isInstanceOf(AccessDeniedException.class);
        service.setPlan(user("head"), user("sales").getId(), MONTH, new BigDecimal("700"));
        var own = service.report(user("sales"), MONTH);
        assertThat(own.sellers()).hasSize(1);
        assertThat(own.sellers().get(0).userId()).isEqualTo(user("sales").getId());
    }

    @Test
    void pageAndPaymentFormFollowRights() throws Exception {
        mvc.perform(get("/crm/plan?year=2031&month=5").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(user("head"))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("plan_0")));
        mvc.perform(get("/crm/plan?year=2031&month=5").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(user("sales"))))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(containsString("plan_0"))));
        mvc.perform(get("/crm/plan?year=9999&month=77").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(user("head"))))
                .andExpect(status().isOk());
        mvc.perform(post("/crm/plan").with(csrf()).param("year", "2031").param("month", "5").param("plan_0", "5")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(user("sales"))))
                .andExpect(status().isForbidden());
        long deal = dealOf("sales");
        paid(deal, "RUB", "100", null, null, null);
        mvc.perform(post("/crm/deals/" + deal + "/payment").with(csrf()).param("equipmentAmount", "60").param("paidOn", "2031-05-12")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(user("sales"))))
                .andExpect(status().is3xxRedirection());
        assertThat(fact("sales")).isEqualByComparingTo("60");
    }

    private static final Period MONTHLY = new Period(MONTH, false);
    private static final Period QUARTERLY = new Period(MONTH, true);

    /** Активная сделка с ожидаемой оплатой. */
    private void expected(long deal, String currency, String amount, String category, LocalDate on) {
        db.update("""
                update crm_deal set state = 'ACTIVE', outcome = '', currency = ?, amount = ?, manager_category = ?,
                expected_payment_on = ?, equipment_amount = null, paid_on = null, paid_on_1c = null where id = ?""", currency,
                amount == null ? null : new BigDecimal(amount), category, on, deal);
    }

    private Forecast forecast(String login, Period period) {
        return service.view(user(login), period).forecast();
    }

    @Test
    void periodBoundariesAndSteps() {
        assertThat(QUARTERLY.months()).containsExactly(YearMonth.of(2031, 4), YearMonth.of(2031, 5), YearMonth.of(2031, 6));
        assertThat(QUARTERLY.quarterNumber()).isEqualTo(2);
        assertThat(new Period(YearMonth.of(2031, 12), true).shift(1).first()).isEqualTo(YearMonth.of(2032, 1));
        assertThat(new Period(YearMonth.of(2031, 1), true).shift(-1).first()).isEqualTo(YearMonth.of(2030, 10));
        assertThat(MONTHLY.shift(-1).months()).containsExactly(YearMonth.of(2031, 4));
    }

    @Test
    void forecastWeighsExpectedDealsByCategoryInTheirPeriod() {
        long a = dealOf("sales");
        long b = dealOf("crm-demo-sales");
        expected(a, "RUB", "1000", "COMMIT", LocalDate.of(2031, 5, 31));
        expected(b, "USD", "10", "BEST_CASE", LocalDate.of(2031, 6, 1));
        assertThat(forecast("head", MONTHLY).amount()).isEqualByComparingTo("900");
        assertThat(forecast("head", QUARTERLY).amount()).as("900 + 10 * 90 * 50%").isEqualByComparingTo("1350");
        assertThat(forecast("head", QUARTERLY).deals()).extracting(u -> u.deal().dealId()).containsExactly(a, b);
        assertThat(forecast("sales", QUARTERLY).deals()).as("менеджер видит только свои").extracting(u -> u.deal().dealId())
                .containsExactly(a);
        expected(a, "RUB", "1000", "PIPELINE", LocalDate.of(2031, 5, 1));
        assertThat(forecast("head", MONTHLY).amount()).isEqualByComparingTo("200");
    }

    @Test
    void forecastLeavesOutPausedLostServiceAndPaidDeals() {
        long a = dealOf("sales");
        expected(a, "RUB", "1000", "COMMIT", LocalDate.of(2031, 5, 10));
        db.update("update crm_deal set deal_type = 'SERVICE' where id = ?", a);
        assertThat(forecast("head", MONTHLY).deals()).as("сервис").isEmpty();
        db.update("update crm_deal set deal_type = 'PROJECT', state = 'PAUSED', reason = 'x', resume_on = ? where id = ?",
                LocalDate.of(2031, 5, 1), a);
        assertThat(forecast("head", MONTHLY).deals()).as("пауза").isEmpty();
        paid(a, "RUB", "1000", null, null, null);
        assertThat(forecast("head", MONTHLY).amount()).as("выиграна, ждем оплату").isEqualByComparingTo("1000");
        paid(a, "RUB", "1000", null, LocalDate.of(2031, 5, 11), null);
        assertThat(forecast("head", MONTHLY).deals()).as("оплачена - уже факт").isEmpty();
        paid(a, "RUB", "1000", null, null, null);
        db.update("update crm_deal set outcome = 'LOST', reason = 'x' where id = ?", a);
        assertThat(forecast("head", MONTHLY).deals()).as("проиграна").isEmpty();
    }

    @Test
    void overdueAndUnpricedDealsAreListedButNotSummed() {
        long a = dealOf("sales");
        long b = dealOf("crm-demo-sales");
        expected(a, "RUB", "1000", "COMMIT", LocalDate.of(2021, 5, 10));
        var past = forecast("head", new Period(YearMonth.of(2021, 5), false));
        assertThat(past.deals()).singleElement().matches(SalesPlanService.Upcoming::overdue);
        assertThat(past.count()).isZero();
        assertThat(past.amount()).isEqualByComparingTo("0");
        expected(a, "", null, "PIPELINE", LocalDate.of(2031, 5, 10));
        expected(b, "EUR", "5", "PIPELINE", LocalDate.of(2031, 5, 11));
        assertThat(forecast("head", MONTHLY).skipped()).isEqualTo(2);
        assertThat(forecast("head", MONTHLY).deals()).hasSize(2);
    }

    @Test
    void quarterSumsPlanAndFactOfItsMonths() {
        var head = user("head");
        long sales = user("sales").getId();
        service.setPlan(head, sales, YearMonth.of(2031, 4), new BigDecimal("1000"));
        service.setPlan(head, sales, MONTH, new BigDecimal("500"));
        service.setPlan(head, 0, MONTH, new BigDecimal("3000"));
        service.setPlan(head, sales, YearMonth.of(2031, 7), new BigDecimal("9999"));
        paid(dealOf("sales"), "RUB", "400", null, LocalDate.of(2031, 6, 30), null);
        var view = service.view(head, QUARTERLY);
        assertThat(view.headline().plan()).as("апрель - сумма менеджеров, май - план отдела").isEqualByComparingTo("4000");
        assertThat(view.headline().fact()).isEqualByComparingTo("400");
        assertThat(view.headline().percent()).isEqualTo(10);
        assertThat(view.months()).extracting(m -> m.line().fact().intValue()).containsExactly(0, 0, 400);
        var own = service.view(user("sales"), QUARTERLY);
        assertThat(own.headline().plan()).as("у менеджера свой план").isEqualByComparingTo("1500");
    }

    @Test
    void pageShowsPeriodSwitchForecastAndUpcomingDeals() throws Exception {
        expected(dealOf("sales"), "RUB", "2500000", "COMMIT", LocalDate.of(2031, 5, 31));
        var head = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(user("head"));
        mvc.perform(get("/crm/plan?year=2031&month=5").with(head)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder("name=\"period\" value=\"month\" checked",
                        "Май 2031", "Сегодня", "Прогноз", "(1 сд.)", "2,2\u00a0млн\u00a0₽", "Предстоящие сделки", "31.05.2031", "2 500 000", "90 %")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Итого за квартал"))));
        mvc.perform(get("/crm/plan?year=2031&month=5&period=quarter").with(head)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.stringContainsInOrder("2 квартал 2031", "Апрель", "Май", "Июнь",
                        "Итого за квартал", "31.05.2031")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("plan_0"))));
        mvc.perform(get("/crm/plan?year=999999999&month=1&period=x").with(head)).andExpect(status().isOk());
    }
}
