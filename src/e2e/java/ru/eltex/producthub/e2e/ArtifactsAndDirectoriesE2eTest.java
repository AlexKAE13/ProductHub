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

    /** Предпросмотр импорта (правки Алекса #4-#8): подсказки линеек и тегов, Tab и Enter ничего не портят, контур из двух вариантов. */
    @Test
    void importPreviewSuggestsLinesAndTagsWithoutAccidentalSubmit() {
        loginAs("product");
        open("/artifacts/upload");
        page.locator("#upload-input").setInputFiles(pdf("e2e preview " + System.nanoTime() + "_EN.pdf"));
        page.locator("#upload-form button[type=submit]").click();
        page.waitForURL("**/artifacts/import/**");
        String previewUrl = page.url();

        assertEquals(java.util.List.of("Только внутренний", "Внешний и внутренний"),
                page.locator("select[name='rows[0].contour'] option").allInnerTexts());

        var drop = page.locator(".suggest-drop:not([hidden]) .suggest-item");
        var line = page.locator("input[name='rows[0].line']");
        line.click();
        assertThat(drop.first()).isVisible();
        assertTrue(drop.count() > 1, "по фокусу виден список линеек");
        drop.filter(new com.microsoft.playwright.Locator.FilterOptions().setHasText("WEP")).first().click();
        assertEquals("WEP", line.inputValue());

        // Tab проходит через поле тегов и ничего не подставляет
        var tags = page.locator("input[name='rows[0].tags']");
        line.focus();
        page.keyboard().press("Tab");
        assertThat(drop.first()).isVisible();
        page.keyboard().press("Tab");
        assertEquals("", tags.inputValue());

        // Тег щелчком, следующий - набором и Enter; Enter не отправляет форму импорта
        tags.click();
        drop.first().click();
        assertTrue(tags.inputValue().endsWith(", "), tags.inputValue());
        tags.pressSequentially("hua");
        assertThat(drop).hasCount(1);
        assertThat(drop.first()).containsText("Huawei");
        page.keyboard().press("Enter");
        assertTrue(tags.inputValue().contains("Huawei"), tags.inputValue());
        page.keyboard().press("Enter");
        page.waitForTimeout(300);
        assertEquals(previewUrl, page.url(), "Enter в поле не запускает импорт");

        // Тип материала выбирается
        var type = page.locator("select[name='rows[0].type']");
        type.selectOption(new com.microsoft.playwright.options.SelectOption().setIndex(1));
        assertEquals(type.locator("option").nth(1).getAttribute("value"), type.inputValue());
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
