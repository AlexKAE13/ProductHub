package ru.eltex.producthub.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.microsoft.playwright.options.FilePayload;

/** Загрузка материалов через браузер (в том числе одинаковые и очень длинные имена) и справочник тегов. */
class ArtifactsAndDirectoriesE2eTest extends E2eBase {

    @Autowired
    JdbcTemplate db;

    private static FilePayload pdf(String name) {
        return new FilePayload(name, "application/pdf", ("%PDF-1.4\n% " + UUID.randomUUID() + "\n").getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void uploadFromSkuCardEndsUpOnTheCard() {
        loginAs("product");
        open("/artifacts/upload?sku=WOP-30LS&type=" + java.net.URLEncoder.encode("Даташит", StandardCharsets.UTF_8));
        page.locator("#upload-input").setInputFiles(pdf("WOP-30LS e2e datasheet_RU.pdf"));
        page.locator("#upload-form button[type=submit]").click();
        page.waitForURL("**/artifacts/import/**");
        page.locator("button.primary[type=submit]").first().click();
        page.waitForURL("**/artifacts/import/runs/**");
        open("/sku/WOP-30LS");
        assertThat(page.locator("main")).containsText("WOP-30LS e2e datasheet");
    }

    @Test
    void veryLongCyrillicFileNameUploads() {
        loginAs("product");
        open("/artifacts/upload");
        String name = "Очень длинное название материала " + "и".repeat(160) + "_RU.pdf";
        page.locator("#upload-input").setInputFiles(pdf(name));
        page.locator("#upload-form button[type=submit]").click();
        page.waitForURL("**/artifacts/import/**");
        assertThat(page.locator("main")).containsText("Очень длинное название");
    }

    @Test
    void tagCreateDuplicateAndDoubleDelete() {
        loginAs("admin");
        open("/directories");
        String value = "E2E тег " + System.nanoTime();
        var form = page.locator("form[action='/directories/tags']");
        form.locator("input[name=value]").fill(value);
        form.locator("button[type=submit]").click();
        page.waitForLoadState();
        assertThat(page.locator("main")).containsText(value);
        // Тот же тег с другим регистром и пробелами - отказ с понятной ошибкой
        form = page.locator("form[action='/directories/tags']");
        form.locator("input[name=value]").fill("  " + value.toUpperCase() + "  ");
        form.locator("button[type=submit]").click();
        assertThat(page.locator("main")).containsText("Такой тег уже есть");

        Long id = db.queryForObject("select id from tag where tag_value = ?", Long.class, value);
        var delete = page.locator("form[action='/directories/tags/" + id + "/delete'] button");
        page.waitForNavigation(() -> delete.click());
        assertEquals(Boolean.TRUE, db.queryForObject("select deleted from tag where id = ?", Boolean.class, id));
        // Повторное нажатие (двойной клик, вторая вкладка): 404, а не ошибка сервера
        var r = page.request().post(url("/directories/tags/" + id + "/delete"),
                com.microsoft.playwright.options.RequestOptions.create().setHeader(csrfHeader(), csrfToken()));
        assertTrue(r.status() < 500, "повторное удаление тега: " + r.status());
    }

    private String csrfHeader() {
        return (String) page.evaluate("() => document.querySelector('meta[name=_csrf_header]').content");
    }

    private String csrfToken() {
        return (String) page.evaluate("() => document.querySelector('meta[name=_csrf]').content");
    }
}
