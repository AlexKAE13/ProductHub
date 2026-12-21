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
}
