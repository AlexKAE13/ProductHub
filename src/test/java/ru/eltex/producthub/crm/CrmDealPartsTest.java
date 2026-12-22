package ru.eltex.producthub.crm;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.search.service.SearchIndexer;

/** Пункты 11-20 сравнения с порталом: спецификация, комментарии, роли, условия, статусы, поиск, Excel, мероприятия, виды. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:crm-parts-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class CrmDealPartsTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate db;
    @Autowired
    SearchIndexer indexer;
    @Autowired
    CrmRepository companies;
    @Autowired
    UserDetailsService users;

    // ---- 11 спецификация ----

    @Test
    @WithUserDetails("sales")
    void specificationLinksToSkuAndShowsOnSkuCard() throws Exception {
        String model = sku();
        send(post("/crm/deals/{id}/items", own()).param("article", " " + model.toLowerCase() + " ").param("quantity", "12"));
        assertEquals(1, count("select count(*) from crm_deal_item i join sku s on s.id = i.sku_id where s.model = ?", model));
        mvc.perform(get("/crm/deals/{id}", own())).andExpect(content().string(containsString("/sku/" + model)));
        mvc.perform(get("/sku/" + model)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Сделки с этим артикулом")))
                .andExpect(content().string(containsString("Wi-Fi на Северной площадке")))
                .andExpect(content().string(containsString("В незакрытых сделках: 12 шт.")));
        mvc.perform(get("/crm/deals").param("article", model)).andExpect(content().string(containsString("Wi-Fi на Северной площадке")));
        send(post("/crm/deals/{id}/items", own()).param("article", model).param("quantity", "1"))
                .andExpect(flash().attribute("error", "crm.deal.error.articleTwice"));
        send(post("/crm/deals/{id}/items", own()).param("article", "---").param("quantity", "1"))
                .andExpect(flash().attribute("error", "crm.deal.error.article"));
    }

    @Test
    @WithUserDetails("sales")
    void skuCardHidesDealsOfOtherManagersAndFromPeopleOutsideCrm() throws Exception {
        String model = sku();
        db.update("insert into crm_deal_item (deal_id, article, article_normalized, sku_id, quantity) "
                + "select ?, model, model_normalized, id, 5 from sku where model = ?", other(), model);
        mvc.perform(get("/sku/" + model)).andExpect(content().string(not(containsString("Связь для Ориона"))));
        mvc.perform(get("/sku/" + model).with(user(users.loadUserByUsername("head"))))
                .andExpect(content().string(containsString("Связь для Ориона")));
        mvc.perform(get("/sku/" + model).with(user(users.loadUserByUsername("partner"))))
                .andExpect(content().string(not(containsString("Сделки с этим артикулом"))));
    }

    @Test
    @WithUserDetails("sales")
    void pastedListUpdatesRepeatsAndReportsBadLines() throws Exception {
        String model = sku();
        send(post("/crm/deals/{id}/items/paste", own()).param("text",
                model + "\t1 200\tсклад\nНОВЫЙ-1;3\nбез количества\n" + model + ";7;итог\nX-1;0\n"))
                .andExpect(flash().attribute("pasteReport", containsString("3, 5")));
        assertEquals(2, count("select count(*) from crm_deal_item where deal_id = ?", own()));
        assertEquals(7, count("select quantity from crm_deal_item where article = ?", model));
        assertEquals(1, count("select count(*) from crm_deal_event where deal_id = ? and kind = 'ITEM'", own()));
        long item = count("select id from crm_deal_item where article = 'НОВЫЙ-1'");
        send(post("/crm/deals/{id}/items/{i}", own(), item).param("quantity", "9").param("note", "x"));
        assertEquals(9, count("select quantity from crm_deal_item where id = ?", item));
        send(post("/crm/deals/{id}/items/{i}/remove", own(), item));
        assertEquals(1, count("select count(*) from crm_deal_item where deal_id = ?", own()));
    }

    // ---- 12 комментарии ----

    @Test
    @WithUserDetails("sales")
    void commentWithFileAppearsInFeedAndCanBeEditedOnlyByAuthor() throws Exception {
        comment("Клиент просит <b>скидку</b>", new MockMultipartFile("files", "../смета.txt", "text/plain", "итого".getBytes(StandardCharsets.UTF_8)));
        long id = count("select max(id) from crm_deal_comment");
        long file = count("select max(id) from crm_deal_comment_file");
        mvc.perform(get("/crm/deals/{id}", own()).param("feed", "COMMENTS"))
                .andExpect(content().string(containsString("Клиент просит &lt;b&gt;скидку")))
                .andExpect(content().string(containsString("смета.txt")));
        mvc.perform(get("/crm/deals/{id}", own()).param("feed", "CHANGES"))
                .andExpect(content().string(not(containsString("Клиент просит"))));
        mvc.perform(get("/crm/deals/{id}/files/{f}", own(), file)).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(content().bytes("итого".getBytes(StandardCharsets.UTF_8)));
        // Чужая сделка с тем же номером файла ничего не отдает
        mvc.perform(get("/crm/deals/{id}/files/{f}", other(), file)).andExpect(status().isNotFound());

        send(post("/crm/deals/{id}/comments/{c}", own(), id).param("text", "Новый текст"));
        assertEquals("Новый текст", text("select details from crm_deal_event where id = (select event_id from crm_deal_comment where id = " + id + ")"));
        mvc.perform(post("/crm/deals/{id}/comments/{c}", own(), id).param("text", "взлом").with(csrf())
                .with(user(users.loadUserByUsername("head")))).andExpect(status().isForbidden());
        mvc.perform(post("/crm/deals/{id}/comments/{c}/remove", own(), id).with(csrf())
                .with(user(users.loadUserByUsername("head")))).andExpect(status().is3xxRedirection());
        mvc.perform(get("/crm/deals/{id}", own())).andExpect(content().string(containsString("Комментарий удален")))
                .andExpect(content().string(not(containsString("Новый текст"))));
        mvc.perform(get("/crm/deals/{id}/files/{f}", own(), file)).andExpect(status().isNotFound());
    }

    @Test
    @WithUserDetails("sales")
    void emptyCommentAndForeignDealAreRejected() throws Exception {
        send(post("/crm/deals/{id}/comments", own()).param("text", "  ")).andExpect(flash().attribute("error", "crm.deal.error.comment"));
        mvc.perform(post("/crm/deals/{id}/comments", other()).param("text", "x").with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post("/crm/deals/{id}/items", other()).param("article", "A1").param("quantity", "1").with(csrf())).andExpect(status().isNotFound());
        assertEquals(0, count("select count(*) from crm_deal_comment"));
    }

    // ---- 13 роли, 16 внешняя команда ----

    @Test
    @WithUserDetails("head")
    void teamMemberHasRoleAndDateAndExternalPartyComesFromContact() throws Exception {
        mvc.perform(get("/crm/deal-dictionaries")).andExpect(content().string(containsString("Аудитор")));
        long role = count("select id from crm_deal_dictionary where name = 'Аудитор'");
        long member = count("select m.user_id from crm_member m join app_user u on u.id = m.user_id where u.login = 'crm-demo-sales'");
        db.update("delete from crm_deal_team where deal_id = ?", own());
        send(post("/crm/deals/{id}/team", own()).param("member", "" + member).param("role", "" + role));
        assertEquals(1, count("select count(*) from crm_deal_team where deal_id = ? and assigned_at is not null and role_id = " + role, own()));
        mvc.perform(get("/crm/deals/{id}", own())).andExpect(content().string(containsString("Аудитор")));
        send(post("/crm/deals/{id}/team/{m}/remove", own(), member));
        assertEquals(0, count("select count(*) from crm_deal_team where deal_id = ?", own()));

        long contact = contact(company(own()), "Иван Проверочный");
        long foreign = contact(company(other()), "Чужой Контакт");
        send(post("/crm/deals/{id}/parties", own()).param("contactId", "" + contact).param("kind", "EXTERNAL").param("position", "1"));
        assertEquals("Иван Проверочный", text("select name from crm_deal_party where contact_id = " + contact));
        send(post("/crm/deals/{id}/parties", own()).param("contactId", "" + foreign).param("kind", "EXTERNAL").param("position", "1"))
                .andExpect(flash().attribute("error", "crm.deal.error.contact"));
        send(post("/crm/deals/{id}/parties", own()).param("kind", "EXTERNAL").param("position", "1"))
                .andExpect(flash().attribute("error", "crm.deal.error.party"));
    }

    // ---- 15 партнер, тип цены, приоритет ----

    @Test
    @WithUserDetails("head")
    void termsAreSavedCheckedAndFiltered() throws Exception {
        mvc.perform(get("/crm/deal-dictionaries"));
        long price = count("select id from crm_deal_dictionary where name = 'Проектная'");
        long partner = company(other());
        long manager = contact(partner, "Менеджер Партнера");
        send(terms().param("priority", "HIGH").param("priceTypeId", "" + price).param("partnerCompanyId", "" + partner));
        send(terms().param("priority", "HIGH").param("priceTypeId", "" + price).param("partnerCompanyId", "" + partner)
                .param("partnerContactId", "" + manager));
        assertEquals(manager, count("select partner_contact_id from crm_deal where id = ?", own()));
        mvc.perform(get("/crm/deals").param("priority", "HIGH").param("priceType", "" + price))
                .andExpect(content().string(containsString("Wi-Fi на Северной площадке")))
                .andExpect(content().string(not(containsString("Связь для Ориона"))))
                .andExpect(content().string(containsString("Высокий приоритет: 1")));
        long stranger = contact(company(own()), "Не Партнер");
        send(terms().param("priority", "LOW").param("partnerCompanyId", "" + partner).param("partnerContactId", "" + stranger))
                .andExpect(flash().attribute("error", "crm.deal.error.partnerContact"));
        // Смена партнера сбрасывает прежнего менеджера
        send(terms().param("priority", "LOW").param("partnerCompanyId", "" + company(own())).param("partnerContactId", "" + manager));
        assertNull(db.queryForObject("select partner_contact_id from crm_deal where id = ?", Long.class, own()));
    }

    // ---- 14 статусы портала ----

    @Test
    @WithUserDetails("head")
    void portalStatusIsMappedByLeaderAndShownOnCard() throws Exception {
        db.update("update crm_deal set legacy_status = 'Проработка' where id = ?", own());
        mvc.perform(get("/crm/portal-statuses")).andExpect(content().string(containsString("Проработка")));
        String stage = "" + count("select stage_id from crm_deal where id = ?", own());
        send(post("/crm/portal-statuses").param("name", "проработка").param("stageId", stage).param("state", "CLOSED"))
                .andExpect(flash().attribute("error", "crm.portalStatus.error.outcome"));
        send(post("/crm/portal-statuses").param("name", "проработка").param("stageId", stage).param("state", "ACTIVE"));
        send(post("/crm/portal-statuses").param("name", "ПРОРАБОТКА").param("stageId", stage).param("state", "ACTIVE"))
                .andExpect(flash().attribute("error", "crm.portalStatus.error.name"));
        mvc.perform(get("/crm/deals/{id}", own())).andExpect(content().string(containsString("соответствует стадии")));
        mvc.perform(get("/crm/portal-statuses").with(user(users.loadUserByUsername("sales")))).andExpect(status().isForbidden());
        mvc.perform(post("/crm/portal-statuses").param("name", "x").param("stageId", stage).param("state", "ACTIVE").with(csrf())
                .with(user(users.loadUserByUsername("sales")))).andExpect(status().isForbidden());
    }

    // ---- 17 поиск ----

    @Test
    @WithUserDetails("sales")
    void commentsAreSearchableOnlyWithinVisibleDeals() throws Exception {
        comment("Нужен криптошлюз для филиала");
        mvc.perform(multipart("/crm/deals/{id}/comments", other()).param("text", "Там тоже криптошлюз").with(csrf())
                .with(user(users.loadUserByUsername("head")))).andExpect(status().is3xxRedirection());
        indexer.reindexAll();
        mvc.perform(get("/search").param("q", "криптошлюз")).andExpect(content().string(containsString("/crm/deals/" + own())))
                .andExpect(content().string(not(containsString("/crm/deals/" + other()))));
        mvc.perform(get("/search").param("q", "криптошлюз").with(user(users.loadUserByUsername("head"))))
                .andExpect(content().string(containsString("/crm/deals/" + other())));
        for (String outsider : new String[] {"partner", "rnd"}) {
            mvc.perform(get("/search").param("q", "криптошлюз").with(user(users.loadUserByUsername(outsider))))
                    .andExpect(content().string(not(containsString("/crm/deals/" + own()))));
        }
        mvc.perform(get("/crm/deals").param("q", "криптошлюз")).andExpect(content().string(not(containsString("Wi-Fi на Северной площадке"))));
        mvc.perform(get("/crm/deals").param("q", "криптошлюз").param("deep", "true"))
                .andExpect(content().string(containsString("Wi-Fi на Северной площадке")));
    }

    // ---- 18 Excel, 20 виды ----

    @Test
    @WithUserDetails("sales")
    void exportHoldsOnlyVisibleDealsAndTheirItems() throws Exception {
        send(post("/crm/deals/{id}/items", own()).param("article", "=1+1").param("quantity", "4"));
        byte[] file = mvc.perform(get("/crm/deals/export")).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString(".xlsx"))).andReturn().getResponse().getContentAsByteArray();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            var deals = book.getSheetAt(0);
            assertEquals(1 + count("select count(*) from crm_deal d where d.deleted = false and (d.owner_id = (select id from app_user where login = 'sales')"
                    + " or exists (select 1 from crm_deal_team t where t.deal_id = d.id and t.user_id = (select id from app_user where login = 'sales')))"),
                    deals.getPhysicalNumberOfRows());
            for (var row : deals) {
                assertEquals(false, row.getCell(2).getStringCellValue().contains("Орион"));
            }
            assertEquals("=1+1", book.getSheetAt(1).getRow(1).getCell(3).getStringCellValue());
            assertEquals(4, book.getSheetAt(1).getRow(1).getCell(5).getNumericCellValue());
        }
    }

    @Test
    @WithUserDetails("sales")
    void savedViewKeepsFiltersAndColumnsAndBelongsToItsOwner() throws Exception {
        String address = "/crm/deals?state=ACTIVE&page=3&cols=COMPANY&cols=PRIORITY";
        send(post("/crm/deals/views").param("name", "Мой срез").param("address", address))
                .andExpect(redirectedUrl("/crm/deals?state=ACTIVE&cols=COMPANY&cols=PRIORITY"));
        mvc.perform(get("/crm/deals?state=ACTIVE&cols=COMPANY&cols=PRIORITY&cols=BAD")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Мой срез"))).andExpect(content().string(containsString("crm-deal-columns")));
        long view = count("select id from crm_saved_view");
        mvc.perform(get("/crm/deals").with(user(users.loadUserByUsername("head")))).andExpect(content().string(not(containsString("Мой срез"))));
        mvc.perform(post("/crm/deals/views/{v}/remove", view).param("address", address).with(csrf())
                .with(user(users.loadUserByUsername("head")))).andExpect(status().isNotFound());
        send(post("/crm/deals/views").param("name", "Чужой адрес").param("address", "https://example.com/crm/deals"))
                .andExpect(redirectedUrl("/crm/deals"));
        assertEquals(1, count("select count(*) from crm_saved_view"));
    }

    // ---- 19 мероприятия ----

    @Test
    @WithUserDetails("head")
    void marketingEventLinksToDealAndCompanyAndSurvivesMerge() throws Exception {
        send(post("/crm/events").param("name", "Выставка Связь").param("heldOn", "2027-04-20"));
        long event = count("select id from crm_marketing_event");
        send(post("/crm/deals/{id}/marketing", own()).param("event", "" + event));
        long from = company(own());
        send(post("/crm/companies/{id}/marketing", from).param("event", "" + event));
        mvc.perform(get("/crm/deals/{id}", own())).andExpect(content().string(containsString("Выставка Связь")));
        mvc.perform(get("/crm/companies/{id}", from)).andExpect(content().string(containsString("Выставка Связь")));
        mvc.perform(get("/crm/companies/{id}", from).param("tab", "history")).andExpect(content().string(containsString("Мероприятие")));
        mvc.perform(get("/crm/deals").param("marketing", "" + event)).andExpect(content().string(containsString("Wi-Fi на Северной площадке")))
                .andExpect(content().string(not(containsString("Связь для Ориона"))));
        mvc.perform(post("/crm/events").param("name", "x").with(csrf()).with(user(users.loadUserByUsername("sales")))).andExpect(status().isForbidden());
        long into = company(other());
        db.update("update crm_deal set partner_company_id = ? where id = ?", from, other());
        companies.mergeInto(from, into);
        assertEquals(1, count("select count(*) from crm_company_marketing where company_id = ?", into));
        assertEquals(into, count("select partner_company_id from crm_deal where id = ?", other()));
        send(post("/crm/deals/{id}/marketing/{e}/remove", own(), event));
        assertEquals(0, count("select count(*) from crm_deal_marketing"));
    }

    @Test
    @WithUserDetails("sales")
    void managerCannotChangeDictionaries() throws Exception {
        mvc.perform(post("/crm/deal-dictionaries/TEAM_ROLE").param("name", "x").with(csrf())).andExpect(status().isForbidden());
    }

    private ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(csrf())).andExpect(status().is3xxRedirection());
    }

    private void comment(String text, MockMultipartFile... files) throws Exception {
        var request = multipart("/crm/deals/{id}/comments", own());
        for (var file : files) {
            request.file(file);
        }
        mvc.perform(request.param("text", text).with(csrf())).andExpect(status().is3xxRedirection());
    }

    private MockHttpServletRequestBuilder terms() {
        return post("/crm/deals/{id}/terms", own()).param("version", "" + count("select version from crm_deal where id = ?", own()));
    }

    private long contact(long company, String name) {
        db.update("insert into crm_contact (company_id, name, position, email, phone) values (?, ?, 'Инженер', '', '')", company, name);
        return count("select max(id) from crm_contact");
    }

    private long company(long deal) {
        return count("select company_id from crm_deal where id = ?", deal);
    }

    private long own() {
        return count("select id from crm_deal where legacy_number = 'DEMO-1042'");
    }

    private long other() {
        return count("select id from crm_deal where legacy_number = 'DEMO-1043'");
    }

    private String sku() {
        var found = db.queryForList("select model from sku where deleted = false and contour = 'EXTERNAL' order by id", String.class);
        if (!found.isEmpty()) {
            return found.getFirst();
        }
        db.update("insert into sku (model, model_normalized, name_ru, line_id, contour, category, owner_id, lifecycle_status, created_at, updated_at) "
                + "select 'TST-1', 'TST1', 'Тест', min(id), 'EXTERNAL', 'Тест', (select id from app_user where login = 'product'), 'PRODUCTION', current_timestamp, current_timestamp from product_line");
        return "TST-1";
    }

    private String text(String sql) {
        return db.queryForObject(sql, String.class);
    }

    private long count(String sql, Object... args) {
        Long value = db.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}
