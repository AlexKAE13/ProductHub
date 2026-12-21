package ru.eltex.producthub.crm;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:crm-loss-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class CrmLossReasonTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Test
    @WithUserDetails("sales")
    void lostDealNeedsReasonFromListAndKeepsCompetitor() throws Exception {
        long deal = demo();
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(status().isOk());
        long version = db.queryForObject("select version from crm_deal where id = ?", Long.class, deal);
        mvc.perform(post("/crm/deals/{id}/close", deal).with(csrf()).param("outcome", "LOST")
                .param("reason", "только текст").param("version", Long.toString(version)))
                .andExpect(status().is3xxRedirection());
        assertEquals("ACTIVE", db.queryForObject("select state from crm_deal where id = ?", String.class, deal));

        long reason = db.queryForObject("select min(id) from crm_loss_reason where active = true", Long.class);
        long rival = addCompetitor("Конкурент А", true);
        mvc.perform(post("/crm/deals/{id}/close", deal).with(csrf()).param("outcome", "LOST").param("lossReason", Long.toString(reason))
                .param("competitor", Long.toString(rival)).param("reason", "дешевле на 10%").param("version", Long.toString(version)))
                .andExpect(status().is3xxRedirection());
        assertEquals("CLOSED", db.queryForObject("select state from crm_deal where id = ?", String.class, deal));
        assertEquals(reason, db.queryForObject("select loss_reason_id from crm_deal where id = ?", Long.class, deal));
        assertEquals(rival, db.queryForObject("select competitor_id from crm_deal where id = ?", Long.class, deal));
        assertEquals("дешевле на 10%", db.queryForObject("select reason from crm_deal where id = ?", String.class, deal));
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(content().string(containsString("Конкурент А")));
        mvc.perform(get("/crm/losses/report")).andExpect(status().isOk()).andExpect(content().string(containsString("Конкурент А")));
    }

    @Test
    @WithUserDetails("sales")
    void hiddenReasonAndCompetitorAreRejectedAndWonDealNeedsNeither() throws Exception {
        long deal = demo();
        mvc.perform(get("/crm/deals/{id}", deal)).andExpect(status().isOk());
        long version = db.queryForObject("select version from crm_deal where id = ?", Long.class, deal);
        long hidden = db.queryForObject("select min(id) from crm_loss_reason", Long.class);
        db.update("update crm_loss_reason set active = false where id = ?", hidden);
        mvc.perform(post("/crm/deals/{id}/close", deal).with(csrf()).param("outcome", "LOST")
                .param("lossReason", Long.toString(hidden)).param("version", Long.toString(version)))
                .andExpect(status().is3xxRedirection());
        assertEquals("ACTIVE", db.queryForObject("select state from crm_deal where id = ?", String.class, deal));

        long ok = db.queryForObject("select min(id) from crm_loss_reason where active = true", Long.class);
        long off = addCompetitor("Скрытый", false);
        mvc.perform(post("/crm/deals/{id}/close", deal).with(csrf()).param("outcome", "LOST").param("lossReason", Long.toString(ok))
                .param("competitor", Long.toString(off)).param("version", Long.toString(version)))
                .andExpect(status().is3xxRedirection());
        assertEquals("ACTIVE", db.queryForObject("select state from crm_deal where id = ?", String.class, deal));

        mvc.perform(post("/crm/deals/{id}/close", deal).with(csrf()).param("outcome", "WON").param("version", Long.toString(version)))
                .andExpect(status().is3xxRedirection());
        assertNull(db.queryForObject("select loss_reason_id from crm_deal where id = ?", Long.class, deal));
        assertEquals("CLOSED", db.queryForObject("select state from crm_deal where id = ?", String.class, deal));
    }

    @Test
    @WithUserDetails("sales")
    void managerCannotEditDictionaries() throws Exception {
        mvc.perform(get("/crm/losses/settings")).andExpect(status().isForbidden());
        mvc.perform(post("/crm/losses/COMPETITOR").with(csrf()).param("name", "Новый")).andExpect(status().isForbidden());
    }

    @Test
    @WithUserDetails("head")
    void headAddsHidesAndRejectsDuplicates() throws Exception {
        mvc.perform(get("/crm/losses/settings")).andExpect(status().isOk()).andExpect(content().string(containsString("Цена")));
        mvc.perform(post("/crm/losses/COMPETITOR").with(csrf()).param("name", "Новый конкурент")).andExpect(status().is3xxRedirection());
        mvc.perform(post("/crm/losses/COMPETITOR").with(csrf()).param("name", "новый КОНКУРЕНТ")).andExpect(status().is3xxRedirection());
        assertEquals(1L, db.queryForObject("select count(*) from crm_competitor where lower(name) = 'новый конкурент'", Long.class));
        long id = db.queryForObject("select id from crm_competitor where name = 'Новый конкурент'", Long.class);
        mvc.perform(post("/crm/losses/COMPETITOR/{id}/active", id).with(csrf()).param("active", "false")).andExpect(status().is3xxRedirection());
        assertEquals(false, db.queryForObject("select active from crm_competitor where id = ?", Boolean.class, id));
    }

    @Test
    void oldFreeTextReasonsAreKeptAsComment() {
        long closedWithText = db.queryForObject("select count(*) from crm_deal where outcome = 'LOST' and reason <> '' and loss_reason_id is null", Long.class);
        long lost = db.queryForObject("select count(*) from crm_deal where outcome = 'LOST' and reason <> ''", Long.class);
        assertEquals(lost, closedWithText);
    }

    private long addCompetitor(String name, boolean active) {
        String team = db.queryForObject("select c.team_code from crm_deal d join crm_company c on c.id = d.company_id where d.legacy_number = 'DEMO-1042'", String.class);
        db.update("insert into crm_competitor (team_code, name, active) values (?, ?, ?)", team, name, active);
        return db.queryForObject("select id from crm_competitor where name = ? and team_code = ?", Long.class, name, team);
    }

    private long demo() {
        return db.queryForObject("select id from crm_deal where legacy_number = 'DEMO-1042'", Long.class);
    }
}
