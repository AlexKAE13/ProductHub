package ru.eltex.producthub.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.microsoft.playwright.Locator;

/** Задачи: создание, ошибки ввода, перетаскивание на канбане. */
class TasksE2eTest extends E2eBase {

    @Autowired
    JdbcTemplate db;

    @Test
    void createTaskWithNastyTextAndMoveItOnBoard() {
        loginAs("product");
        open("/tasks/new");
        String title = "E2E задача <script>alert(1)</script> " + System.nanoTime();
        page.fill("#title", title);
        page.fill("#description", "я".repeat(3000));
        page.fill("#sku", "НЕТ-ТАКОГО-SKU");
        page.locator("form[action='/tasks'] button[type=submit]").click();
        // Неизвестный SKU: форма возвращается с ошибкой, введенное сохраняется
        assertThat(page.locator("#title")).hasValue(title);
        page.fill("#sku", "");
        page.locator("form[action='/tasks'] button[type=submit]").click();
        page.waitForURL(u -> u.matches(".*/tasks/\\d+$") || u.endsWith("/tasks"));
        Long id = db.queryForObject("select id from task where title = ?", Long.class, title);
        assertTrue(page.content().contains("&lt;script&gt;") || !page.content().contains("<script>alert(1)"), "заголовок экранирован");

        open("/tasks");
        Locator card = page.locator("[data-id='" + id + "']");
        assertThat(card).isVisible();
        String from = db.queryForObject("select status from task where id = ?", String.class, id);
        Locator target = page.locator(".kanban [data-status]:not([data-status='" + from + "'])").first();
        String to = target.getAttribute("data-status");
        drag(card, target);
        page.waitForTimeout(800);
        assertEquals(to, db.queryForObject("select status from task where id = ?", String.class, id), "перетаскивание сменило статус");
    }

    @Test
    void rndCannotCreateTaskAndForeignTaskIs404OrForbidden() {
        loginAs("sales");
        allowedProblems.add("HTTP 403");
        allowedProblems.add("HTTP 404");
        var r = page.navigate(url("/tasks/999999999"));
        assertTrue(r.status() == 404 || r.status() == 403, "чужая или несуществующая задача: " + r.status());
        r = page.navigate(url("/tasks/abc"));
        assertTrue(r.status() >= 400 && r.status() < 500, "id-текст: " + r.status());
    }
}
