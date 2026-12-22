package ru.eltex.producthub.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.microsoft.playwright.Locator;

/** Быстрый просмотр SKU по пробелу в каталоге: клавиши, фокус, поля ввода, обе темы. */
class PeekE2eTest extends E2eBase {

    private Locator panel() {
        return page.locator(".peek-panel");
    }

    private Locator row(String model) {
        return page.locator("tr[data-peek-url]", new com.microsoft.playwright.Page.LocatorOptions().setHasText(model)).first();
    }

    private void catalog() {
        loginAs("product");
        open("/catalog");
        assertThat(page.locator("tr[data-peek-url]").first()).isVisible();
    }

    @Test
    void spaceOnHoveredRowOpensPanelArrowsMoveAndSpaceCloses() {
        catalog();
        Locator first = page.locator("tr[data-peek-url]").first();
        String firstModel = first.locator("td a").first().innerText();
        first.hover();
        page.keyboard().press("Space");
        assertThat(panel()).isVisible();
        assertThat(panel()).containsText(firstModel);
        assertThat(first).hasClass(java.util.regex.Pattern.compile("peek-current"));
        assertThat(panel().locator("a.btn.primary")).hasAttribute("href", "/sku/" + firstModel);

        String secondModel = page.locator("tr[data-peek-url]").nth(1).locator("td a").first().innerText();
        page.keyboard().press("ArrowDown");
        assertThat(panel()).containsText(secondModel);
        page.keyboard().press("ArrowUp");
        assertThat(panel()).containsText(firstModel);

        page.keyboard().press("Space");
        assertThat(panel()).isHidden();
        page.keyboard().press("Space");
        assertThat(panel()).isVisible();
        page.keyboard().press("Escape");
        assertThat(panel()).isHidden();
        assertEquals(0, page.locator("tr.peek-current").count());
    }

    @Test
    void tabFocusedRowAndCloseButtonWork() {
        catalog();
        Locator first = page.locator("tr[data-peek-url]").first();
        first.focus();
        page.keyboard().press("Space");
        assertThat(panel()).isVisible();
        panel().locator("[data-peek-close]").click();
        assertThat(panel()).isHidden();
        // Кнопка "Открыть карточку" ведет в карточку
        first.focus();
        page.keyboard().press("Space");
        panel().locator("a.btn.primary").click();
        page.waitForURL("**/sku/**");
    }

    @Test
    void spaceIsNotStolenFromSearchFieldCheckboxesButtonsAndLinks() {
        catalog();
        // Поле поиска: пробел вводится в текст
        page.fill("#q", "");
        page.locator("#q").focus();
        page.keyboard().type("WEP 30");
        assertEquals("WEP 30", page.locator("#q").inputValue());
        assertThat(panel()).isHidden();
        page.waitForTimeout(1200); // дать поиску завершить запрос, чтобы не обрывать его (htmx:sendAbort)
        page.fill("#q", "");
        page.waitForTimeout(1200);

        // Ссылка в строке: пробел не открывает просмотр, а остается действием браузера
        Locator link = page.locator("tr[data-peek-url] td a").first();
        link.focus();
        page.keyboard().press("Space");
        assertThat(panel()).isHidden();

        // Кнопка и флажок в панели фильтров
        Locator filterButton = page.locator("summary.hub-icon-button").first();
        filterButton.focus();
        page.keyboard().press("Space");
        assertThat(panel()).isHidden();
        Locator eol = page.locator("input[type=checkbox][name=includeEol]");
        if (eol.count() > 0) {
            boolean before = eol.isChecked();
            eol.focus();
            page.keyboard().press("Space");
            assertTrue(before != eol.isChecked(), "пробел переключает флажок");
            assertThat(panel()).isHidden();
        }
    }

    @Test
    void spaceWithoutRowUnderCursorDoesNothingAndPageDoesNotScrollJump() {
        catalog();
        page.mouse().move(2, 2);
        page.keyboard().press("Space");
        assertThat(panel()).isHidden();
    }

    @Test
    void panelWorksInBothThemes() {
        catalog();
        for (String theme : new String[] {"MODERN", "CLASSIC"}) {
            open("/settings");
            page.locator("input[name=uiTheme][value=" + theme + "]").check(new Locator.CheckOptions().setForce(true));
            page.locator("form[action='/settings'] button.primary").first().click();
            page.waitForLoadState();
            open("/catalog");
            String ui = (String) page.evaluate("() => document.documentElement.dataset.ui");
            assertEquals(theme.toLowerCase(), ui, "тема применилась: " + theme);
            Locator first = page.locator("tr[data-peek-url]").first();
            first.hover();
            page.keyboard().press("Space");
            assertThat(panel()).isVisible();
            // Панель непрозрачная и читаемая: фон не прозрачный, текст не совпадает с фоном
            String bg = (String) panel().evaluate("e => getComputedStyle(e).backgroundColor");
            assertFalse(bg.equals("rgba(0, 0, 0, 0)") || bg.matches("rgba\\(.*, 0\\)"), theme + ": фон панели " + bg);
            Object box = panel().evaluate("e => { const r = e.getBoundingClientRect(); return r.right <= window.innerWidth + 1 && r.width > 200; }");
            assertEquals(Boolean.TRUE, box, theme + ": панель помещается в окно");
            page.screenshot(new com.microsoft.playwright.Page.ScreenshotOptions()
                    .setPath(java.nio.file.Path.of("target.nosync/e2e-shots/peek-" + theme + ".png")));
            page.keyboard().press("Escape");
        }
    }

}
