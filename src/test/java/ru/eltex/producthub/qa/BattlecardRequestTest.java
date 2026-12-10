package ru.eltex.producthub.qa;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import ru.eltex.producthub.common.FormValidationException;
import ru.eltex.producthub.importer.SeedImportService;
import ru.eltex.producthub.qa.domain.BattlecardRequest;
import ru.eltex.producthub.qa.domain.BattlecardRequestStatus;
import ru.eltex.producthub.qa.service.BattlecardRequestService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.HubUserDetailsService;
import ru.eltex.producthub.sku.service.SkuService;
import ru.eltex.producthub.task.domain.RelatedType;
import ru.eltex.producthub.task.domain.Task;
import ru.eltex.producthub.task.domain.TaskStatus;
import ru.eltex.producthub.task.domain.TaskType;
import ru.eltex.producthub.task.repo.TaskRepository;
import ru.eltex.producthub.task.service.TaskService;

/** Заявки на battle card с карточки SKU: права, проверки, задача владельцу и ее закрытие (комментарий №19). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
class BattlecardRequestTest {

    @Autowired
    BattlecardRequestService service;
    @Autowired
    TaskService tasks;
    @Autowired
    TaskRepository taskRepository;
    @Autowired
    SkuService skuService;
    @Autowired
    HubUserDetailsService users;
    @Autowired
    SeedImportService importer;
    @Autowired
    MockMvc mvc;
    @Autowired
    ru.eltex.producthub.notify.service.NotificationService notifications;
    @Autowired
    EntityManagerFactory emf;

    HubUserDetails product;
    HubUserDetails sales;
    HubUserDetails partner;
    Long skuId;

    @BeforeEach
    void setUp() {
        importer.execute("test");
        product = users.loadUserByUsername("product");
        sales = users.loadUserByUsername("sales");
        partner = users.loadUserByUsername("partner");
        skuId = skuService.findIdByModel("WEP-550K");
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private Task openTask(Long requestId) {
        List<Task> open = taskRepository.findOpenByRelated(RelatedType.BC_REQUEST, requestId);
        assertEquals(1, open.size(), "одна открытая задача на заявку");
        return open.get(0);
    }

    @Test
    void everyInternalRoleCanRequestAndPartnerCannot() {
        for (String login : List.of("product", "service", "sales", "rnd", "head", "admin")) {
            BattlecardRequest r = service.create(skuId, "Huawei", null, "от " + login, users.loadUserByUsername(login));
            assertEquals(BattlecardRequestStatus.NEW, r.getStatus());
        }
        assertThrows(AccessDeniedException.class, () -> service.create(skuId, "Huawei", null, null, partner));
        assertTrue(service.forSku(skuId, partner).open().isEmpty(), "партнер не видит заявки");
    }

    @Test
    void vendorOrModelIsRequired() {
        var e = assertThrows(FormValidationException.class, () -> service.create(skuId, "  ", "", "только коммент", sales));
        assertEquals("validation.bcRequest.target", e.getErrors().get("vendor"));
        assertThrows(FormValidationException.class, () -> service.create(skuId, "x".repeat(201), null, null, sales));
        assertThrows(FormValidationException.class, () -> service.create(skuId, "Huawei", null, "x".repeat(2001), sales));
        // только модель тоже подходит
        BattlecardRequest r = service.create(skuId, null, "AirEngine 5761-" + unique(), null, sales);
        assertTrue(r.target().startsWith("AirEngine 5761"));
    }

    @Test
    void requestCreatesTaskForSkuOwnerAndDoneClosesIt() {
        String model = "AirEngine " + unique();
        BattlecardRequest r = service.create(skuId, "Huawei", model, "Тендер, сравнить цену", sales);
        Task t = openTask(r.getId());
        assertEquals(TaskType.REQUEST_BATTLECARD, t.getType());
        assertTrue(t.getTitle().contains("WEP-550K vs Huawei " + model), t.getTitle());
        assertTrue(t.getDescription().contains("Тендер, сравнить цену"));
        assertTrue(service.forSku(skuId, product).open().stream().anyMatch(x -> x.getId().equals(r.getId())),
                "заявка видна на карточке");

        assertThrows(AccessDeniedException.class, () -> service.resolve(r.getId(), true, null, sales),
                "менеджер сам заявку не закрывает");
        service.resolve(r.getId(), true, "Загрузил в материалы", product);
        assertEquals(BattlecardRequestStatus.DONE, service.get(r.getId()).getStatus());
        assertTrue(taskRepository.findOpenByRelated(RelatedType.BC_REQUEST, r.getId()).isEmpty(), "задача закрыта");
        assertTrue(service.forSku(skuId, product).open().stream().noneMatch(x -> x.getId().equals(r.getId())),
                "выполненная заявка уходит из списка");
        assertThrows(FormValidationException.class, () -> service.resolve(r.getId(), false, null, product));
    }

    @Test
    void rejectClosesTaskToo() {
        BattlecardRequest r = service.create(skuId, "Cisco " + unique(), null, null, sales);
        openTask(r.getId());
        service.resolve(r.getId(), false, "Есть общий battle card", product);
        assertEquals(BattlecardRequestStatus.REJECTED, service.get(r.getId()).getStatus());
        assertTrue(taskRepository.findOpenByRelated(RelatedType.BC_REQUEST, r.getId()).isEmpty());
    }

    @Test
    void doneOnBoardNotifiesRequestAuthorOnceAndOwnActionDoesNot() {
        HubUserDetails admin = users.loadUserByUsername("admin");
        long before = notifications.unreadCount(sales);
        BattlecardRequest r = service.create(skuId, "Juniper " + unique(), null, null, sales);
        tasks.move(openTask(r.getId()).getId(), TaskStatus.DONE, admin);
        assertEquals(before + 1, notifications.unreadCount(sales), "автор заявки получил уведомление");
        // повторный перевод и ответ на карточке дублей не дают
        assertThrows(FormValidationException.class, () -> service.resolve(r.getId(), true, null, product));
        assertEquals(before + 1, notifications.unreadCount(sales));
        // свое действие не уведомляет
        long adminBefore = notifications.unreadCount(admin);
        BattlecardRequest own = service.create(skuId, "Aruba " + unique(), null, null, admin);
        tasks.move(openTask(own.getId()).getId(), TaskStatus.DONE, admin);
        assertEquals(adminBefore, notifications.unreadCount(admin));
    }

    @Test
    void movingTaskOnBoardUpdatesRequest() {
        HubUserDetails admin = users.loadUserByUsername("admin");
        BattlecardRequest r = service.create(skuId, "Ruckus " + unique(), null, null, sales);
        Task t = openTask(r.getId());
        tasks.move(t.getId(), TaskStatus.IN_PROGRESS, admin);
        assertEquals(BattlecardRequestStatus.IN_PROGRESS, service.get(r.getId()).getStatus());
        tasks.move(t.getId(), TaskStatus.DONE, admin);
        assertEquals(BattlecardRequestStatus.DONE, service.get(r.getId()).getStatus());
    }

    @Test
    void requestsOnCardUseFixedNumberOfQueries() {
        for (int i = 0; i < 5; i++) {
            service.create(skuId, "Vendor" + i + unique(), null, null, i % 2 == 0 ? sales : product);
        }
        service.forSku(skuId, product);
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        var view = service.forSku(skuId, product);
        view.open().forEach(r -> r.getAuthor().getFullName());
        assertTrue(view.open().size() >= 5);
        // заявки с авторами одним запросом и роли авторов одной пачкой; вендоры из кэша тегов
        assertTrue(stats.getPrepareStatementCount() <= 2, "запросов: " + stats.getPrepareStatementCount());
    }

    @Test
    void cardShowsButtonAndFormPostsRequest() throws Exception {
        mvc.perform(get("/sku/WEP-550K").with(user(sales)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Предложить battle card")));
        mvc.perform(post("/skus/" + skuId + "/battlecard-requests").with(user(sales)).with(csrf())
                        .param("vendor", "Huawei").param("model", "<script>alert(1)</script>"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Заявка отправлена")))
                .andExpect(content().string(not(containsString("<script>alert(1)"))));
        mvc.perform(post("/skus/" + skuId + "/battlecard-requests").with(user(sales)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Укажите вендора или модель устройства")));
        mvc.perform(post("/skus/" + skuId + "/battlecard-requests").with(user(partner)).with(csrf())
                        .param("vendor", "Huawei"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/skus/999999999/battlecard-requests").with(user(sales)).with(csrf())
                        .param("vendor", "Huawei"))
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyProductResolvesOverWeb() throws Exception {
        BattlecardRequest r = service.create(skuId, "Juniper " + unique(), null, null, sales);
        mvc.perform(post("/battlecard-requests/" + r.getId() + "/done").with(user(sales)).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/battlecard-requests/" + r.getId() + "/done").with(user(product)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Заявка отмечена выполненной")));
        mvc.perform(post("/battlecard-requests/999999999/reject").with(user(product)).with(csrf()))
                .andExpect(status().isNotFound());
    }
}
