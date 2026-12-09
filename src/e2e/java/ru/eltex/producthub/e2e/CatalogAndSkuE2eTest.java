package ru.eltex.producthub.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.microsoft.playwright.Locator;

/** Каталог и карточка SKU: поиск, разделы, сортировка, создание SKU и ошибки ввода. */
class CatalogAndSkuE2eTest extends E2eBase {

    @Autowired
    JdbcTemplate db;

    @Test
    void searchInEveryFamilyTabNeverHangs() {
        // Жалоба Осокина 09.12.2026: "при поиске в неверном разделе страницы устройств зависают" (/catalog?q=WOP)
        loginAs("osokin");
        open("/catalog");
        page.fill("#q", "WOP");
        assertThat(results()).containsText("WOP-30L");
        List<String> tabs = page.locator(".seg-opt").allInnerTexts();
        assertTrue(tabs.size() > 2, "разделы каталога: " + tabs);
        for (String tab : tabs) {
            long start = System.currentTimeMillis();
            page.locator(".seg-opt", new com.microsoft.playwright.Page.LocatorOptions().setHasText(tab)).first().click();
            page.waitForLoadState();
            assertResponsive("раздел " + tab + " с поиском WOP");
            assertThat(results()).isVisible();
            assertTrue(System.currentTimeMillis() - start < HANG_MS, "раздел " + tab + " открывался слишком долго");
        }
        // В "чужом" разделе ничего нет, и это сообщение, а не пустой экран
        page.locator(".seg-opt", new com.microsoft.playwright.Page.LocatorOptions().setHasText("Media")).first().click();
        assertThat(results()).containsText("Ничего не найдено");
        // Быстрый ввод и стирание не оставляют страницу в подвешенном состоянии
        for (String q : List.of("W", "WO", "WOP", "WOP-", "WOP-3", "", "MES", "несуществующее", "<script>", "%", "_")) {
            page.fill("#q", q);
        }
        page.fill("#q", "WOP");
        page.locator(".seg-opt", new com.microsoft.playwright.Page.LocatorOptions().setHasText("Wi-Fi")).first().click();
        assertThat(results()).containsText("WOP-30L");
        assertResponsive("после быстрого ввода");
    }

    @Test
    void directLinkFromCommentOpensAndShowsResults() {
        loginAs("osokin");
        open("/catalog?q=WOP&sort=model&dir=asc&family=&line=&category=&status=&owner=&tag=");
        assertThat(results()).containsText("WOP-30LS");
        open("/catalog?q=WOP&family=MES");
        assertThat(results()).containsText("Ничего не найдено");
        open("/catalog?q=WOP&family=%D0%BD%D0%B5%D1%82-%D1%82%D0%B0%D0%BA%D0%BE%D0%B3%D0%BE&sort=%3Cscript%3E&dir=up&page=-5");
        assertThat(results()).isVisible();
    }

    @Test
    void rowClickOpensCardAndBackKeepsSearch() {
        loginAs("product");
        open("/catalog");
        page.fill("#q", "WEP-30L");
        Locator row = results().locator("tr", new Locator.LocatorOptions().setHasText("WEP-30L")).first();
        row.click();
        page.waitForURL("**/sku/**");
        assertThat(page.locator("h1")).containsText("WEP-30L");
        page.goBack();
        assertThat(page.locator("#q")).hasValue("WEP-30L");
    }

    @Test
    void createSkuValidatesAndRejectsDuplicateAndDoubleSubmitCreatesOne() {
        loginAs("product");
        open("/skus/new");
        // Пустая форма: браузер не отправляет (required), сервер тоже не должен падать
        page.locator("form[action='/skus'] button[type=submit]").click();
        assertTrue(page.url().endsWith("/skus/new"), "пустая форма не уходит: " + page.url());

        // Существующий артикул - понятная ошибка
        fillSku("WEP-30L");
        page.locator("form[action='/skus'] button[type=submit]").click();
        assertThat(page.locator("main")).containsText("уже есть");

        // Новый артикул с кириллицей и спецсимволами, двойной клик по "Создать"
        String model = "ТЕСТ-E2E <b>1</b> & \"q\"";
        fillSku(model);
        page.locator("form[action='/skus'] button[type=submit]").dblclick();
        page.waitForURL("**/sku/**");
        assertThat(page.locator("h1")).containsText("ТЕСТ-E2E <b>1</b>");
        assertEquals(1, db.queryForObject("select count(*) from sku where model = ?", Integer.class, model), "двойной клик создал дубль");
    }

    private void fillSku(String model) {
        page.fill("#model", model);
        page.locator("#lineId").selectOption(new com.microsoft.playwright.options.SelectOption().setIndex(1));
        page.locator("#category-choice").selectOption(new com.microsoft.playwright.options.SelectOption().setIndex(1));
        page.locator("#ownerId").selectOption(new com.microsoft.playwright.options.SelectOption().setIndex(1));
        page.locator("#lifecycleStatus").selectOption(new com.microsoft.playwright.options.SelectOption().setIndex(1));
    }

    @Test
    void salesSeesCatalogButCannotCreateSku() {
        loginAs("sales");
        open("/catalog");
        assertThat(results()).isVisible();
        assertThat(page.locator("a[href='/skus/new']")).hasCount(0);
        allowedProblems.add("HTTP 403");
        var response = page.navigate(url("/skus/new"));
        assertEquals(403, response.status());
        assertThat(page.locator("body")).containsText("Нет доступа");
    }
}
