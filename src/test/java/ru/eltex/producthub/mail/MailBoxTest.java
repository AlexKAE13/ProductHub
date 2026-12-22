package ru.eltex.producthub.mail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.mail.domain.MailBox.Action;
import ru.eltex.producthub.mail.domain.MailBox.Change;
import ru.eltex.producthub.mail.domain.MailBox.Draft;
import ru.eltex.producthub.mail.domain.MailBox.Folder;
import ru.eltex.producthub.mail.domain.MailBox.MailRuleException;
import ru.eltex.producthub.mail.domain.MailBox.Query;
import ru.eltex.producthub.mail.domain.MailBox.Row;
import ru.eltex.producthub.mail.service.MailBoxService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.HubUserDetailsService;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mail-box-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class MailBoxTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Autowired
    HubUserDetailsService users;

    @Autowired
    MailBoxService mail;

    HubUserDetails head;
    long account;

    @BeforeEach
    void open() {
        head = users.loadUserByUsername("head");
        account = mail.accounts(head).getFirst().id();
    }

    @Test
    void examplesAreCreatedOnceAndDoNotReturnAfterAccountsAreDeleted() {
        assertEquals(2, mail.accounts(head).size());
        mail.accounts(head).forEach(a -> mail.deleteAccount(head, a.id()));
        assertTrue(mail.accounts(head).isEmpty());
    }

    @Test
    void mailboxIsVisibleOnlyToItsOwnerEvenForTeamLead() throws Exception {
        HubUserDetails sales = users.loadUserByUsername("sales");
        long foreignAccount = mail.accounts(sales).getFirst().id();
        long foreign = db.queryForObject("select min(id) from mail_message where account_id = ?", Long.class, foreignAccount);
        assertThrows(ResponseStatusException.class, () -> mail.conversation(head, foreign));
        assertThrows(ResponseStatusException.class, () -> rows(foreignAccount, Folder.INBOX, "", ""));
        assertThrows(ResponseStatusException.class, () -> mail.change(head, new Change(List.of(foreign), Action.MOVE, Folder.TRASH, null, false)));
        assertThrows(ResponseStatusException.class, () -> mail.save(head, draft(null, foreignAccount, "", "")));
        assertThrows(ResponseStatusException.class, () -> mail.save(head, new Draft(null, account, "", "", "", "", "", foreign, null)));
        assertThrows(ResponseStatusException.class, () -> mail.save(head, new Draft(null, account, "", "", "", "", "", null, foreign)));
        assertThrows(ResponseStatusException.class, () -> mail.deleteAccount(head, foreignAccount));
        assertThrows(ResponseStatusException.class, () -> mail.addFolder(head, foreignAccount, "Чужая"));
        assertThrows(AccessDeniedException.class, () -> mail.boxes(users.loadUserByUsername("rnd")));
        mvc.perform(get("/mail/box/letters/{id}", foreign).with(user(head))).andExpect(status().isNotFound());
    }

    @Test
    void draftIsCleanedSavedInPlaceAndSentOnlyWithValidRecipients() {
        long id = mail.save(head, draft(null, account, "не адрес", "<b>Привет</b><script>alert(1)</script><img src=x onerror=alert(1)><a href=\"javascript:alert(1)\">x</a>"));
        assertEquals(id, mail.save(head, draft(id, account, "", "<b onclick=\"x()\">Привет</b>")));
        String html = mail.conversation(head, id).letters().getFirst().html();
        assertEquals("<b>Привет</b>", html);
        assertThrows(MailRuleException.class, () -> mail.send(head, draft(id, account, "", "Текст")));
        assertThrows(MailRuleException.class, () -> mail.send(head, draft(id, account, "a@example.test, мусор", "Текст")));
        mail.send(head, draft(id, account, "Ольга <Olga@Example.test>; b@example.test", "Текст"));
        var sent = mail.conversation(head, id).letters().getFirst();
        assertEquals(Folder.SENT, sent.folder());
        assertEquals("olga@example.test", sent.email());
        assertThrows(MailRuleException.class, () -> mail.save(head, draft(id, account, "", "Правка отправленного")));
        assertThrows(MailRuleException.class, () -> mail.discard(head, id));
    }

    @Test
    void replyStaysInThreadAndUnsafeMarkupIsRemoved() {
        Row offer = row("Re: Коммерческое предложение");
        assertEquals(2, offer.size());
        long reply = mail.send(head, new Draft(null, account, offer.email(), "", "", "Re: ответ", "<p>Да</p><iframe src=\"//x\"></iframe>", offer.id(), null));
        var thread = mail.conversation(head, offer.id());
        assertEquals(3, thread.letters().size());
        assertEquals(reply, thread.letters().getFirst().id());
        assertEquals("<p>Да</p>", thread.letters().getFirst().html());
        assertEquals("Игорь Савельев", thread.letters().getFirst().name());
    }

    @Test
    void moveReturnsPreviousPlacesForUndoAndDraftsAreNotMixedWithLetters() {
        Row letter = row("Реквизиты для договора");
        var places = mail.change(head, new Change(List.of(letter.id()), Action.MOVE, Folder.TRASH, null, false));
        assertEquals(Folder.INBOX, places.getFirst().folder());
        assertTrue(rows(account, Folder.INBOX, "Реквизиты", "").isEmpty());
        mail.change(head, new Change(List.of(letter.id()), Action.MOVE, places.getFirst().folder(), null, true));
        assertEquals(1, rows(account, Folder.INBOX, "реквизиты", "").size());

        long draft = mail.save(head, draft(null, account, "", "Черновик"));
        assertThrows(MailRuleException.class, () -> mail.change(head, new Change(List.of(draft), Action.MOVE, Folder.INBOX, null, false)));
        assertThrows(MailRuleException.class, () -> mail.change(head, new Change(List.of(letter.id()), Action.MOVE, Folder.DRAFTS, null, false)));

        long folder = mail.addFolder(head, account, "Проекты");
        mail.change(head, new Change(List.of(letter.id()), Action.MOVE, Folder.CUSTOM, folder, false));
        assertEquals(1, mail.rows(head, new Query(account, Folder.CUSTOM, folder, "", "", 0)).rows().size());
        long otherFolder = mail.addFolder(head, mail.accounts(head).getLast().id(), "Другой ящик");
        assertThrows(MailRuleException.class, () -> mail.change(head, new Change(List.of(letter.id()), Action.MOVE, Folder.CUSTOM, otherFolder, false)));
        mail.deleteFolder(head, folder);
        assertEquals(1, rows(account, Folder.INBOX, "реквизиты", "").size());
    }

    @Test
    void searchTreatsWildcardsAsTextAndFiltersWork() {
        assertTrue(rows(account, Folder.INBOX, "%", "").isEmpty());
        assertEquals(1, rows(account, Folder.INBOX, "vlan", "").size());
        assertEquals(1, rows(account, Folder.INBOX, "", "flagged").size());
        assertEquals(3, rows(account, Folder.INBOX, "", "unread").size());
        assertTrue(rows(account, Folder.INBOX, "", "client").isEmpty());
    }

    @Test
    void senderIsAddedToCompanyAndLettersAppearInCards() throws Exception {
        long deal = db.queryForObject("select min(id) from crm_deal where state = 'ACTIVE'", Long.class);
        long company = db.queryForObject("select company_id from crm_deal where id = ?", Long.class, deal);
        long active = db.queryForObject("select count(*) from crm_deal where company_id = ? and state = 'ACTIVE' and deleted = false", Long.class, company);
        Row letter = row("Реквизиты для договора");
        assertTrue(mail.conversation(head, letter.id()).unknown());
        mail.addContact(head, letter.id(), company, "Ольга Миронова", "Закупки");
        assertThrows(MailRuleException.class, () -> mail.addContact(head, letter.id(), company, "Ольга", ""));

        var found = mail.conversation(head, letter.id());
        assertFalse(found.unknown());
        assertEquals(company, found.companies().getFirst().id());
        if (active == 1) {
            assertEquals(deal, found.deal().id());
        }
        assertEquals(1, rows(account, Folder.INBOX, "", "client").size());
        assertTrue(mail.companyTalks(head, company).getFirst().incoming());
        mail.assignDeal(head, letter.id(), deal);
        assertEquals(1, mail.dealTalks(head, deal).size());
        // Коллега видит карточку, но не чужую переписку
        HubUserDetails colleague = users.loadUserByUsername("product");
        db.update("delete from crm_member where user_id = ?", colleague.getId());
        db.update("insert into crm_member (user_id, team_code, is_lead) select ?, team_code, true from crm_member where user_id = ?", colleague.getId(), head.getId());
        assertTrue(mail.companyTalks(colleague, company).isEmpty());

        mail.send(head, new Draft(null, account, letter.email(), "", "", "Re", "Ответ", letter.id(), null));
        assertFalse(mail.dealTalks(head, deal).getFirst().incoming());
        mail.assignDeal(head, letter.id(), null);
        mvc.perform(get("/mail/deals/{id}", deal).with(user(head))).andExpect(status().isOk());
        mvc.perform(get("/mail/companies/{id}", company).with(user(head))).andExpect(status().isOk());
    }

    @Test
    void hiddenDealCannotBeAssignedOrShown() {
        HubUserDetails sales = users.loadUserByUsername("sales");
        long own = mail.accounts(sales).getFirst().id();
        long letter = db.queryForObject("select min(id) from mail_message where account_id = ?", Long.class, own);
        long deal = db.queryForObject("select min(id) from crm_deal", Long.class);
        db.update("update crm_deal set owner_id = ? where id = ?", head.getId(), deal);
        db.update("delete from crm_deal_team where deal_id = ?", deal);
        assertThrows(ResponseStatusException.class, () -> mail.assignDeal(sales, letter, deal));
        db.update("update mail_thread set deal_id = ? where id = (select thread_id from mail_message where id = ?)", deal, letter);
        assertNull(mail.conversation(sales, letter).deal());
    }

    @Test
    void onlyExternalMaterialsCanBeAttachedAndSent() {
        db.update("insert into artifact_type (name) values ('Тип для писем')");
        long type = db.queryForObject("select id from artifact_type where name = 'Тип для писем'", Long.class);
        long external = material(type, "EXTERNAL");
        long internal = material(type, "INTERNAL");
        long id = mail.save(head, draft(null, account, "a@example.test", "Текст"));
        assertThrows(MailRuleException.class, () -> mail.attachMaterial(head, id, internal));
        assertEquals(1, mail.materials(head, "Даташит теста").size());
        assertNotNull(mail.attachMaterial(head, id, external));
        // Материал закрыли после того, как приложили: письмо с ним не уходит
        db.update("update artifact set contour = 'INTERNAL' where title = 'Даташит теста EXTERNAL'");
        clearJpa();
        assertThrows(MailRuleException.class, () -> mail.send(head, draft(id, account, "a@example.test", "Текст")));
    }

    @Test
    void fileIsAttachedDownloadedForwardedAndHiddenFromOthers() throws Exception {
        long id = mail.save(head, draft(null, account, "a@example.test", "Текст"));
        mvc.perform(multipart("/mail/box/drafts/{id}/files", id).file(new MockMultipartFile("file", "../план.html", "text/html", "<script>".getBytes()))
                .with(user(head)).with(csrf())).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("план.html"));
        long file = mail.conversation(head, id).letters().getFirst().files().getFirst().id();
        var response = mvc.perform(get("/mail/box/files/{id}", file).with(user(head))).andExpect(status().isOk()).andReturn().getResponse();
        assertEquals("application/octet-stream", response.getContentType());
        assertTrue(response.getHeader("Content-Disposition").startsWith("attachment"));
        mvc.perform(get("/mail/box/files/{id}", file).with(user(users.loadUserByUsername("sales")))).andExpect(status().isNotFound());
        mvc.perform(multipart("/mail/box/drafts/{id}/files", id).file(new MockMultipartFile("file", "пусто.txt", "text/plain", new byte[0]))
                .with(user(head)).with(csrf())).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error").value("Файл пустой"));

        mail.send(head, draft(id, account, "a@example.test", "Текст"));
        mvc.perform(post("/mail/box/files/{id}/delete", file).with(user(head)).with(csrf())).andExpect(status().isUnprocessableContent());
        long forward = mail.save(head, new Draft(null, account, "", "", "", "Fwd", "Текст", null, id));
        assertEquals(1, mail.conversation(head, forward).letters().getFirst().files().size());
    }

    @Autowired
    jakarta.persistence.EntityManager em;

    private void clearJpa() {
        em.flush();
        em.clear();
    }

    private long material(long type, String contour) {
        String title = "Даташит теста " + contour;
        db.update("insert into artifact (title, type_id, language, status, contour, owner_id, last_reviewed_at, review_period_days, review_due_at, created_by, created_at, updated_at) "
                + "values (?, ?, 'RU', 'ACTUAL', ?, ?, now(), 180, now(), 'head', now(), now())", title, type, contour, head.getId());
        long artifact = db.queryForObject("select id from artifact where title = ?", Long.class, title);
        db.update("insert into artifact_version (artifact_id, version_no, uploaded_by, uploaded_at) values (?, 1, 'head', now())", artifact);
        long version = db.queryForObject("select id from artifact_version where artifact_id = ?", Long.class, artifact);
        db.update("update artifact set current_version_id = ? where id = ?", version, artifact);
        db.update("insert into artifact_file (version_id, file_name, stored_path, size_bytes, mime_type, sha256, role) values (?, ?, 'x', 10, 'application/pdf', ?, 'MAIN')",
                version, contour + ".pdf", contour);
        return db.queryForObject("select id from artifact_file where version_id = ?", Long.class, version);
    }

    private static Draft draft(Long id, long account, String to, String html) {
        return new Draft(id, account, to, "", "", "Тема", html, null, null);
    }

    private List<Row> rows(long box, Folder folder, String q, String filter) {
        return mail.rows(head, new Query(box, folder, null, q, filter, 0)).rows();
    }

    private Row row(String subject) {
        return rows(account, Folder.INBOX, "", "").stream().filter(r -> r.subject().equals(subject)).findFirst().orElseThrow();
    }
}
