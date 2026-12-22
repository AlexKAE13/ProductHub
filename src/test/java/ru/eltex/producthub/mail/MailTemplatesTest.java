package ru.eltex.producthub.mail;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mail-templates-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class MailTemplatesTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Autowired
    UserDetailsService users;

    @Test
    void sharedTemplatesAreEditedOnlyByLeadAndPersonalAreHiddenFromOthers() throws Exception {
        mvc.perform(get("/mail/templates").with(as("sales"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Запрос статуса")));
        long shared = db.queryForObject("select min(id) from mail_template where owner_id is null", Long.class);
        mvc.perform(post("/mail/templates/{id}", shared).with(as("sales")).with(csrf()).param("name", "Чужое")).andExpect(status().isForbidden());
        mvc.perform(post("/mail/templates/{id}/delete", shared).with(as("sales")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/mail/templates").with(as("sales")).with(csrf()).param("name", "Всем").param("shared", "true"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/mail/templates/{id}", shared).with(as("head")).with(csrf()).param("name", "Статус").param("subject", "Тема")
                .param("body", "Текст")).andExpect(status().is3xxRedirection());
        assertEquals("Статус", db.queryForObject("select name from mail_template where id = ?", String.class, shared));

        mvc.perform(post("/mail/templates").with(as("sales")).with(csrf()).param("name", "Мой шаблон").param("body", "Текст"))
                .andExpect(status().is3xxRedirection());
        long own = db.queryForObject("select id from mail_template where name = 'Мой шаблон'", Long.class);
        mvc.perform(get("/mail/templates").with(as("sales"))).andExpect(content().string(containsString("Мой шаблон")));
        mvc.perform(get("/mail/templates").with(as("head"))).andExpect(content().string(not(containsString("Мой шаблон"))));
        mvc.perform(post("/mail/templates/{id}", own).with(as("head")).with(csrf()).param("name", "Чужое")).andExpect(status().isNotFound());
        mvc.perform(post("/mail/templates/{id}/delete", own).with(as("sales")).with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(get("/mail/templates").with(as("sales"))).andExpect(content().string(not(containsString("Мой шаблон"))));
    }

    @Test
    void mailTabIsMarkedAsTestAndOpenOnlyToCrmTeam() throws Exception {
        mvc.perform(get("/mail").with(as("sales"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Тестовый функционал.")))
                .andExpect(content().string(containsString("Запрос статуса")));
        mvc.perform(get("/mail").with(as("rnd"))).andExpect(status().isForbidden());
    }

    @Test
    void deletedStartingSetDoesNotReturn() throws Exception {
        mvc.perform(get("/mail/templates").with(as("head"))).andExpect(status().isOk());
        db.update("update mail_template set deleted = true");
        mvc.perform(get("/mail/templates").with(as("head"))).andExpect(content().string(containsString("Шаблонов пока нет")));
    }

    @Test
    @WithUserDetails("head")
    void letterIsFilledFromDealAndForeignDealIsRejected() throws Exception {
        long deal = db.queryForObject("select min(id) from crm_deal", Long.class);
        long company = db.queryForObject("select company_id from crm_deal where id = ?", Long.class, deal);
        String name = db.queryForObject("select name from crm_deal where id = ?", String.class, deal);
        long contact = contact(company, "Савельев Игорь Петрович", "saveliev@example.test");
        contact(company, "Без Почты", "");
        mvc.perform(get("/mail/deals/{id}", deal)).andExpect(status().isOk())
                .andExpect(content().string(containsString("saveliev@example.test")))
                .andExpect(content().string(not(containsString("Без Почты"))));
        long template = db.queryForObject("select id from mail_template where name = 'Запрос статуса'", Long.class);
        mvc.perform(get("/mail/text").param("company", "" + company).param("contact", "" + contact).param("deal", "" + deal)
                        .param("template", "" + template)).andExpect(status().isOk())
                .andExpect(jsonPath("$.to").value("saveliev@example.test"))
                .andExpect(jsonPath("$.subject").value(name + ": есть ли новости?"))
                .andExpect(jsonPath("$.body").value(containsString("Игорь Петрович, добрый день!")));
        mvc.perform(get("/mail/compose").param("company", "" + company).param("contact", "" + contact)).andExpect(status().isOk())
                .andExpect(content().string(containsString("saveliev@example.test")));

        long other = db.queryForObject("select min(id) from crm_company where id <> ?", Long.class, company);
        long stranger = contact(other, "Ольга", "olga@example.test");
        mvc.perform(get("/mail/text").param("company", "" + other).param("contact", "" + stranger).param("deal", "" + deal))
                .andExpect(status().isNotFound());
        mvc.perform(get("/mail/text").param("company", "" + company).param("contact", "" + stranger)).andExpect(status().isNotFound());
        mvc.perform(get("/crm/companies/{id}", company)).andExpect(status().isOk())
                .andExpect(content().string(containsString("data-copy-email=\"saveliev@example.test\"")));
    }

    @Test
    void contactsOfInvisibleCompanyAreNotDisclosedAndCrmMembershipIsRequired() throws Exception {
        long company = db.queryForObject("select min(id) from crm_company", Long.class);
        long contact = contact(company, "Ольга", "olga@example.test");
        db.update("delete from crm_assignment where company_id = ?", company);
        mvc.perform(get("/mail/text").with(as("sales")).param("company", "" + company).param("contact", "" + contact))
                .andExpect(status().isNotFound());
        mvc.perform(get("/mail/templates").with(as("rnd"))).andExpect(status().isForbidden());
    }

    private long contact(long company, String name, String email) {
        db.update("insert into crm_contact (company_id, name, position, email, phone) values (?, ?, '', ?, '')", company, name, email);
        return db.queryForObject("select max(id) from crm_contact", Long.class);
    }

    private RequestPostProcessor as(String login) {
        return user(users.loadUserByUsername(login));
    }
}
