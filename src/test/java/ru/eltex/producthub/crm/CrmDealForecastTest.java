package ru.eltex.producthub.crm;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** PH-14 и PH-15: тип, категория, ожидаемая дата оплаты и линейки сделки. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:crm-forecast-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class CrmDealForecastTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Test
    void existingDealsGetDefaults() {
        assertEquals(0, count("select count(*) from crm_deal where deal_type <> 'PROJECT' or manager_category <> 'PIPELINE'"));
        assertEquals(0, count("select count(*) from crm_deal where expected_payment_on is not null"));
    }

    @Test
    @WithUserDetails("sales")
    void managerSavesForecastFieldsAndLinesAndChangesAreAudited() throws Exception {
        long deal = demo();
        long a = line("WEP");
        long b = line("WOP");
        mvc.perform(get("/crm/deals/{id}/edit", deal)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Ожидаемая дата оплаты")));
        mvc.perform(edit(deal).param("dealType", "TENDER").param("managerCategory", "COMMIT")
                        .param("expectedPaymentOn", "2027-03-15")
                        .param("lineIds", id(a), id(b)).param("lineShares[" + a + "]", "60").param("lineShares[" + b + "]", "40"))
                .andExpect(status().is3xxRedirection());
        assertEquals("TENDER", db.queryForObject("select deal_type from crm_deal where id = ?", String.class, deal));
        assertEquals("COMMIT", db.queryForObject("select manager_category from crm_deal where id = ?", String.class, deal));
        assertEquals(2, count("select count(*) from crm_deal_line where deal_id = ?", deal));
        assertEquals(3, count("select count(*) from crm_deal_event where deal_id = ? and kind = 'UPDATED' and details in "
                + "('Тип сделки','Категория менеджера','Ожидаемая дата оплаты','Линейки') and details <> ''", deal) - 1);
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Тендер")))
                .andExpect(content().string(containsString("15.03.2027")))
                .andExpect(content().string(containsString("/crm/lines/" + a)));
    }

    @Test
    @WithUserDetails("sales")
    void rejectsSharesNotSummingTo100AndCommitWithoutDate() throws Exception {
        long deal = demo();
        long a = line("WEP");
        long b = line("WOP");
        mvc.perform(edit(deal).param("lineIds", id(a), id(b)).param("lineShares[" + a + "]", "60").param("lineShares[" + b + "]", "30"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Сумма долей линеек должна быть равна 100.")));
        mvc.perform(edit(deal).param("managerCategory", "COMMIT"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Для категории Commit")));
        assertEquals(0, count("select count(*) from crm_deal_line where deal_id = ?", deal));
        assertEquals("PIPELINE", db.queryForObject("select manager_category from crm_deal where id = ?", String.class, deal));
    }

    @Test
    @WithUserDetails("sales")
    void managerSeesOnlyOwnDealsOnLinePageAndAmountIsSplitByShare() throws Exception {
        long own = demo();
        long other = count("select id from crm_deal where legacy_number = 'DEMO-1043'");
        long a = line("WEP");
        db.update("update crm_deal set amount = 1000, currency = 'RUB' where id = ?", own);
        db.update("insert into crm_deal_line (deal_id, line_id, share_percent) values (?, ?, 25)", own, a);
        db.update("insert into crm_deal_line (deal_id, line_id, share_percent) values (?, ?, 100)", other, a);
        mvc.perform(get("/crm/lines/{id}", a)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Wi-Fi на Северной площадке")))
                .andExpect(content().string(containsString("250")))
                .andExpect(content().string(not(containsString("Связь для Ориона"))));
    }

    @Test
    @WithUserDetails("head")
    void leaderSeesTeamDealsOnLinePage() throws Exception {
        long a = line("WEP");
        db.update("insert into crm_deal_line (deal_id, line_id, share_percent) values (?, ?, 100)", demo(), a);
        db.update("insert into crm_deal_line (deal_id, line_id, share_percent) values (?, ?, 100)",
                count("select id from crm_deal where legacy_number = 'DEMO-1043'"), a);
        mvc.perform(get("/crm/lines/{id}", a)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Wi-Fi на Северной площадке")))
                .andExpect(content().string(containsString("Связь для Ориона")));
    }

    @Test
    @WithUserDetails("sales")
    void managerCannotEditAnotherManagersDeal() throws Exception {
        long other = count("select id from crm_deal where legacy_number = 'DEMO-1043'");
        mvc.perform(edit(other).param("dealType", "STOCK")).andExpect(status().isNotFound());
        assertEquals("PROJECT", db.queryForObject("select deal_type from crm_deal where id = ?", String.class, other));
    }

    @Test
    @WithUserDetails("sales")
    void unknownLineIsRejected() throws Exception {
        mvc.perform(get("/crm/lines/{id}", 999999)).andExpect(status().isNotFound());
        long deal = demo();
        mvc.perform(edit(deal).param("lineIds", "999999").param("lineShares[999999]", "100"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("неизвестная линейка")));
    }

    private MockHttpServletRequestBuilder edit(long deal) {
        var row = db.queryForMap("select * from crm_deal where id = ?", deal);
        return post("/crm/deals/{id}/edit", deal).with(csrf())
                .param("name", (String) row.get("name")).param("companyId", row.get("company_id").toString())
                .param("pipelineId", row.get("pipeline_id").toString()).param("ownerId", row.get("owner_id").toString())
                .param("direction", (String) row.get("direction")).param("version", row.get("version").toString())
                .param("amount", row.get("amount").toString()).param("currency", (String) row.get("currency"));
    }

    private long demo() {
        return count("select id from crm_deal where legacy_number = 'DEMO-1042'");
    }

    private long line(String code) {
        return count("select id from product_line where code = ?", code);
    }

    private long count(String query, Object... args) {
        return db.queryForObject(query, Long.class, args);
    }

    private static String id(long value) {
        return Long.toString(value);
    }
}
