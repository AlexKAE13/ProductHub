package ru.eltex.producthub.notify;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import ru.eltex.producthub.notify.domain.NotificationType;
import ru.eltex.producthub.notify.domain.ObjectRef;
import ru.eltex.producthub.notify.service.NotificationDraft;
import ru.eltex.producthub.notify.service.NotificationService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.HubUserDetailsService;

/**
 * Уведомления и подписки. Тесты без общей транзакции: уведомления сохраняются при фиксации транзакции источника,
 * поэтому каждый запрос фиксируется по-настоящему, а данные тестов разводятся уникальными названиями.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:notify-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.import.on-first-start=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
class NotificationsTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate db;

    @Autowired
    HubUserDetailsService users;

    @Autowired
    NotificationService notifications;

    @Autowired
    TransactionTemplate tx;

    HubUserDetails sales;
    HubUserDetails sales2;
    HubUserDetails head;
    HubUserDetails product;
    HubUserDetails service;

    @BeforeEach
    void users() {
        sales = (HubUserDetails) users.loadUserByUsername("sales");
        sales2 = (HubUserDetails) users.loadUserByUsername("crm-demo-sales");
        head = (HubUserDetails) users.loadUserByUsername("head");
        product = (HubUserDetails) users.loadUserByUsername("product");
        service = (HubUserDetails) users.loadUserByUsername("service");
    }

    private static String marker() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private long count(HubUserDetails u, NotificationType type, String titleLike) {
        return db.queryForObject("select count(*) from notification where recipient_id = ? and type = ? and title like ?",
                Long.class, u.getId(), type.name(), "%" + titleLike + "%");
    }

    private long id(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    private long version(long deal) {
        return id("select version from crm_deal where id = ?", deal);
    }

    /** Новая сделка менеджера sales в демо-компании, созданная от имени автора. */
    private long newDeal(HubUserDetails author, String name) throws Exception {
        long company = id("select company_id from crm_deal where legacy_number = 'DEMO-1042'");
        long pipeline = id("select pipeline_id from crm_deal where legacy_number = 'DEMO-1042'");
        mvc.perform(post("/crm/deals").with(user(author)).with(csrf()).param("name", name).param("pipelineId", String.valueOf(pipeline))
                        .param("companyId", String.valueOf(company)).param("ownerId", String.valueOf(sales.getId()))
                        .param("direction", "Wi-Fi"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("toast", "toast.created"));
        return id("select id from crm_deal where name = ?", name);
    }

    private long nextStage(long deal) {
        return id("""
                select s.id from crm_stage s join crm_deal d on d.pipeline_id = s.pipeline_id
                where d.id = ? and s.sort_order > (select sort_order from crm_stage where id = d.stage_id)
                order by s.sort_order limit 1""", deal);
    }

    // ------------------------------------------------------------------ задачи

    @Test
    void assignedTaskNotifiesAssigneeButNotAuthor() throws Exception {
        String title = "Задача " + marker();
        mvc.perform(post("/tasks").with(user(product)).with(csrf()).param("title", title).param("type", "MANUAL")
                        .param("assigneeId", String.valueOf(service.getId())).param("priority", "NORMAL"))
                .andExpect(status().is3xxRedirection());
        assertEquals(1, count(service, NotificationType.TASK_ASSIGNED, title));
        assertEquals(0, count(product, NotificationType.TASK_ASSIGNED, title));

        String own = "Себе " + marker();
        mvc.perform(post("/tasks").with(user(product)).with(csrf()).param("title", own).param("type", "MANUAL")
                        .param("assigneeId", String.valueOf(product.getId())))
                .andExpect(status().is3xxRedirection());
        assertEquals(0, count(product, NotificationType.TASK_ASSIGNED, own));

        // Колокольчик показывает счетчик, переход по уведомлению ведет на задачу и отмечает прочитанным
        long n = id("select id from notification where recipient_id = ? and title = ?", service.getId(), title);
        long task = id("select id from task where title = ?", title);
        mvc.perform(get("/notifications/badge").with(user(service))).andExpect(status().isOk())
                .andExpect(content().string(containsString("notifBadge")));
        mvc.perform(get("/notifications/panel").with(user(service))).andExpect(status().isOk())
                .andExpect(content().string(containsString(title)));
        mvc.perform(get("/notifications/{id}/open", n).with(user(product))).andExpect(redirectedUrl("/notifications"));
        mvc.perform(get("/notifications/{id}/open", n).with(user(service))).andExpect(redirectedUrl("/tasks/" + task));
        assertTrue(db.queryForObject("select read_at is not null from notification where id = ?", Boolean.class, n));
    }

    @Test
    void disabledTypeIsNotDelivered() throws Exception {
        mvc.perform(post("/notifications/settings").with(user(service)).with(csrf())
                        .param("enabled", "TASK_COMMENT", "TASK_DONE"))
                .andExpect(redirectedUrl("/notifications/settings"))
                .andExpect(flash().attribute("toast", "toast.saved"));
        String title = "Выключено " + marker();
        try {
            mvc.perform(post("/tasks").with(user(product)).with(csrf()).param("title", title).param("type", "MANUAL")
                    .param("assigneeId", String.valueOf(service.getId()))).andExpect(status().is3xxRedirection());
            assertEquals(0, count(service, NotificationType.TASK_ASSIGNED, title));
            mvc.perform(get("/notifications/settings").with(user(service))).andExpect(status().isOk())
                    .andExpect(content().string(containsString("Вам назначена задача")));
        } finally {
            db.update("delete from notification_preference where user_id = ?", service.getId());
        }
    }

    // ------------------------------------------------------------------ CRM

    @Test
    void dealSubscribersGetOneMergedNotificationPerChangeAndNeverTheirOwn() throws Exception {
        String name = "Сделка " + marker();
        long deal = newDeal(head, name);
        // Ответственный (sales) и создатель (head) подписаны автоматически, ответственный узнал о новой сделке
        assertEquals(Boolean.TRUE, db.queryForObject("select active from notification_subscription where user_id = ? and object_type = 'CRM_DEAL' and object_id = ?",
                Boolean.class, sales.getId(), deal));
        assertEquals(Boolean.TRUE, db.queryForObject("select active from notification_subscription where user_id = ? and object_type = 'CRM_DEAL' and object_id = ?",
                Boolean.class, head.getId(), deal));
        assertEquals(1, count(sales, NotificationType.CRM_DEAL_CHANGED, name));

        mvc.perform(post("/crm/deals/{id}/stage", deal).with(user(head)).with(csrf())
                .param("stage", String.valueOf(nextStage(deal))).param("version", String.valueOf(version(deal))))
                .andExpect(redirectedUrl("/crm/deals/" + deal));
        assertEquals(1, count(sales, NotificationType.CRM_DEAL_STAGE, name));
        assertEquals(0, count(head, NotificationType.CRM_DEAL_STAGE, name));

        // Правка с несколькими изменениями (название и ответственный) - одно уведомление на получателя,
        // и только тем, кто сделку видит
        String renamed = name + " (новая)";
        long company = id("select company_id from crm_deal where id = ?", deal);
        long pipeline = id("select pipeline_id from crm_deal where id = ?", deal);
        mvc.perform(post("/crm/deals/{id}/edit", deal).with(user(head)).with(csrf()).param("name", renamed)
                        .param("pipelineId", String.valueOf(pipeline)).param("companyId", String.valueOf(company))
                        .param("ownerId", String.valueOf(sales2.getId())).param("direction", "Wi-Fi")
                        .param("version", String.valueOf(version(deal))))
                .andExpect(status().is3xxRedirection());
        assertEquals(1, count(sales2, NotificationType.CRM_DEAL_CHANGED, renamed), "новый ответственный подписан и уведомлен");
        assertEquals(0, count(sales, NotificationType.CRM_DEAL_CHANGED, renamed), "прежний ответственный сделку больше не видит");
        String summary = db.queryForObject("select summary from notification where recipient_id = ? and title = ?",
                String.class, sales2.getId(), renamed);
        assertTrue(summary.contains("Ответственный"), summary);
    }

    @Test
    void explicitUnsubscribeSurvivesAutoSubscriptionAndButtonWorksWithHtmx() throws Exception {
        String name = "Отписка " + marker();
        long deal = newDeal(head, name);
        mvc.perform(get("/crm/deals/{id}", deal).with(user(sales))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Вы подписаны")));
        mvc.perform(post("/notifications/subscriptions/CRM_DEAL/{id}", deal).with(user(sales)).with(csrf())
                        .header("HX-Request", "true").param("subscribe", "false"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Подписаться")))
                .andExpect(content().string(not(containsString("<html"))))
                .andExpect(header().string("HX-Trigger", containsString("hub-toast")));
        mvc.perform(post("/crm/deals/{id}/stage", deal).with(user(head)).with(csrf())
                .param("stage", String.valueOf(nextStage(deal))).param("version", String.valueOf(version(deal))))
                .andExpect(status().is3xxRedirection());
        assertEquals(0, count(sales, NotificationType.CRM_DEAL_STAGE, name));
        assertEquals(Boolean.FALSE, db.queryForObject("select active from notification_subscription where user_id = ? and object_type = 'CRM_DEAL' and object_id = ?",
                Boolean.class, sales.getId(), deal));
        // Подписки видны в настройках, отписка без JS возвращает туда же
        mvc.perform(post("/notifications/subscriptions/CRM_DEAL/{id}", deal).with(user(sales)).with(csrf())
                        .param("subscribe", "true"))
                .andExpect(redirectedUrl("/crm/deals/" + deal))
                .andExpect(flash().attribute("toast", "notify.subscribed"));
        mvc.perform(get("/notifications/settings").with(user(sales))).andExpect(status().isOk())
                .andExpect(content().string(containsString(name)));
    }

    @Test
    void cannotSubscribeToInvisibleDealAndOutsidersAreNotNotified() throws Exception {
        long foreign = id("select id from crm_deal where legacy_number = 'DEMO-1043'");
        mvc.perform(post("/notifications/subscriptions/CRM_DEAL/{id}", foreign).with(user(sales)).with(csrf())
                .param("subscribe", "true")).andExpect(status().isForbidden());
        mvc.perform(post("/notifications/subscriptions/CRM_DEAL/{id}", foreign).with(user(product)).with(csrf())
                .param("subscribe", "true")).andExpect(status().isForbidden());
        // Подписка, оставшаяся с прошлых времен (например, менеджера убрали из команды), не дает уведомлений
        db.update("insert into notification_subscription (user_id, object_type, object_id, active, manual, created_at) values (?, 'CRM_DEAL', ?, true, true, current_timestamp)",
                sales.getId(), foreign);
        try {
            String note = "Заметка " + marker();
            mvc.perform(post("/crm/deals/{id}/events", foreign).with(user(head)).with(csrf()).param("kind", "NOTE")
                    .param("eventOn", "2026-12-01").param("text", note)).andExpect(status().is3xxRedirection());
            assertEquals(0, db.queryForObject("select count(*) from notification where recipient_id = ? and summary like ?",
                    Long.class, sales.getId(), "%" + note + "%"));
            assertEquals(1, db.queryForObject("select count(*) from notification where recipient_id = ? and summary like ?",
                    Long.class, sales2.getId(), "%" + note + "%"));
        } finally {
            db.update("delete from notification_subscription where user_id = ? and object_id = ?", sales.getId(), foreign);
        }
    }

    @Test
    void companyChangesReachResponsibleManagers() throws Exception {
        long company = id("select company_id from crm_deal where legacy_number = 'DEMO-1042'");
        String contact = "Контакт " + marker();
        mvc.perform(post("/crm/companies/{id}/contacts", company).with(user(head)).with(csrf()).param("name", contact)
                .param("position", "Инженер").param("email", "x@example.test").param("phone", ""))
                .andExpect(status().is3xxRedirection());
        long forSales = db.queryForObject("select count(*) from notification where recipient_id = ? and type = 'CRM_COMPANY_CHANGED' and summary like ?",
                Long.class, sales.getId(), "%" + contact + "%");
        assertEquals(1, forSales);
        assertEquals(0, db.queryForObject("select count(*) from notification where recipient_id = ? and summary like ?",
                Long.class, head.getId(), "%" + contact + "%"));
        // Без роли продаж уведомления CRM не показываются
        mvc.perform(get("/notifications").with(user(sales))).andExpect(status().isOk())
                .andExpect(content().string(containsString(contact)));
    }

    // ------------------------------------------------------------------ сервис

    @Test
    void notificationsAreDroppedWhenTheSourceTransactionRollsBack() {
        String title = "Откат " + marker();
        try {
            tx.executeWithoutResult(status -> {
                notifications.publish(NotificationDraft.direct(NotificationType.TASK_ASSIGNED, ObjectRef.of(ObjectRef.TASK, 1),
                        title, "", "/tasks/1", product.getId(), Set.of(service.getId())));
                throw new IllegalStateException("откат");
            });
        } catch (IllegalStateException expected) {
            // ожидаемо
        }
        assertEquals(0, count(service, NotificationType.TASK_ASSIGNED, title));
        tx.executeWithoutResult(status -> {
            for (String s : List.of("первое", "второе", "первое")) {
                notifications.publish(NotificationDraft.direct(NotificationType.TASK_ASSIGNED, ObjectRef.of(ObjectRef.TASK, 1),
                        title, s, "/tasks/1", product.getId(), Set.of(service.getId(), product.getId())));
            }
        });
        assertEquals(1, count(service, NotificationType.TASK_ASSIGNED, title));
        assertEquals(0, count(product, NotificationType.TASK_ASSIGNED, title));
        assertEquals("первое; второе", db.queryForObject("select summary from notification where title = ?", String.class, title));
    }

    @Test
    void readAllAndPagesWork() throws Exception {
        String title = "Прочитать " + marker();
        notifications.publish(NotificationDraft.direct(NotificationType.TASK_DONE, null, title, "", "https://evil.example",
                null, Set.of(product.getId())));
        long n = id("select id from notification where title = ?", title);
        mvc.perform(get("/notifications").with(user(product)).param("show", "unread")).andExpect(status().isOk())
                .andExpect(content().string(containsString(title)));
        // Внешняя ссылка не открывается
        mvc.perform(get("/notifications/{id}/open", n).with(user(product))).andExpect(redirectedUrl("/notifications"));
        mvc.perform(post("/notifications/read-all").with(user(product)).with(csrf()))
                .andExpect(redirectedUrl("/notifications")).andExpect(flash().attribute("toast", "notify.allRead"));
        assertEquals(0, db.queryForObject("select count(*) from notification where recipient_id = ? and read_at is null",
                Long.class, product.getId()));
        mvc.perform(get("/notifications").with(user(partner()))).andExpect(status().isForbidden());
    }

    private HubUserDetails partner() {
        return (HubUserDetails) users.loadUserByUsername("partner");
    }
}
