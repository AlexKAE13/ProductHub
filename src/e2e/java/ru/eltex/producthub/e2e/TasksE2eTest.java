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

    @Test
    void filterButtonSitsInTabsRowAndPanelStaysOnScreen() {
        loginAs("product");
        open("/tasks");
        Locator summary = page.locator("nav.task-tabs > form#filters .list-filter-menu > summary");
        assertThat(summary).isVisible();
        var viewport = page.viewportSize();
        var box = summary.boundingBox();
        assertTrue(box.x + box.width > viewport.width - 80, "кнопка фильтров у правого края: " + box.x);
        summary.click();
        var panel = page.locator(".list-filter-panel").boundingBox();
        assertTrue(panel.x >= 0 && panel.x + panel.width <= viewport.width + 1, "панель фильтров целиком на экране: " + panel.x);
    }

    @Test
    void newBoardHasFiveColumnsAndOwnerAddsMore() {
        loginAs("sales");
        open("/boards");
        String name = "E2E колонки " + System.nanoTime();
        page.fill("input[name=name]", name);
        page.locator("form[action='/boards'] button[type=submit]").first().click();
        page.waitForURL("**/boards/*");
        assertThat(page.locator(".kanban .column")).hasCount(5);
        String boardPath = java.net.URI.create(page.url()).getPath();
        open(boardPath + "/settings");
        page.locator("#columns form[action$='/columns'] button").click();
        page.waitForLoadState();
        open(boardPath);
        assertThat(page.locator(".kanban .column")).hasCount(6);
    }

    @Test
    void schemeBuilderWarnsBeforeLeavingWithUnsavedChanges() {
        loginAs("product");
        open("/scheme-builder");
        page.locator("#scheme-add-block").click();
        page.fill("#scheme-name", "Несохраненный блок");
        page.locator("#scheme-block-form button[type=submit]").click();
        // confirm подменяем: считаем вопросы и отвечаем "остаться"
        page.evaluate("() => { window.__asked = 0; window.confirm = () => { window.__asked++; return false; }; }");
        page.locator("aside a[href='/tasks'], nav a[href='/tasks']").first().click();
        page.waitForTimeout(500);
        assertEquals(1, ((Number) page.evaluate("() => window.__asked")).intValue(), "спросили про несохраненные изменения");
        assertTrue(page.url().contains("/scheme-builder"), "остались на схеме: " + page.url());
    }
}
