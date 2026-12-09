package ru.eltex.producthub.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.options.SelectOption;

/** CRM: компании, площадки, сделки, канбан, схема "Структура" и карта ЛПР, доступ по ролям. */
class CrmE2eTest extends E2eBase {

    @Autowired
    JdbcTemplate db;

    private long createCompany(String name) {
        open("/crm/companies/new");
        page.fill("#name", name);
        page.fill("#region", "Сибирь");
        page.locator("form[action='/crm/companies'] button[type=submit]").click();
        page.waitForURL("**/crm/companies/*");
        return db.queryForObject("select id from crm_company where name = ?", Long.class, name.strip());
    }

    @Test
    void companyFormRejectsEmptyAndDuplicateAndEscapesHtml() {
        loginAs("sales");
        open("/crm/companies/new");
        page.fill("#name", "   ");
        page.locator("form[action='/crm/companies'] button[type=submit]").click();
        assertTrue(page.url().contains("/crm/companies"), page.url());
        assertEquals(0, db.queryForObject("select count(*) from crm_company where trim(name) = ''", Integer.class));

        String name = "ООО <b>Ёлка</b> & \"Ко\" " + System.nanoTime();
        long id = createCompany(name);
        assertThat(page.locator("h1")).containsText("<b>Ёлка</b>");

        // Та же компания второй раз - не молчаливый дубль
        open("/crm/companies/new");
        page.fill("#name", name);
        page.locator("form[action='/crm/companies'] button[type=submit]").click();
        page.waitForLoadState();
        int copies = db.queryForObject("select count(*) from crm_company where name = ?", Integer.class, name);
        assertTrue(copies == 1 || page.locator("main").innerText().toLowerCase().contains("уже"),
                "повторная компания создана без предупреждения (" + copies + " шт.)");
        assertTrue(id > 0);
    }

    @Test
    void siteDealBoardAndStructureSchemeSurviveReload() {
        loginAs("sales");
        String company = "E2E Компания " + System.nanoTime();
        long companyId = createCompany(company);

        // Площадка: пустое название - ошибка, нормальное - сохраняется
        open("/crm/companies/" + companyId + "/sites/new");
        page.locator("main form button[type=submit]").click();
        assertEquals(0, db.queryForObject("select count(*) from crm_site where company_id = ?", Integer.class, companyId));
        page.fill("#name", "Склад №1 «Северный»");
        page.locator("main form button[type=submit]").click();
        page.waitForLoadState();
        assertEquals(1, db.queryForObject("select count(*) from crm_site where company_id = ?", Integer.class, companyId));

        // Сделка через форму с поиском компании, двойной клик по "Сохранить"
        open("/crm/deals/new");
        String deal = "E2E сделка " + System.nanoTime();
        page.fill("#name", deal);
        page.fill("#deal-company-search", company.substring(0, 12));
        page.locator("#deal-company-results [role=option]", new com.microsoft.playwright.Page.LocatorOptions().setHasText(company)).first().click();
        page.fill("#direction", "Wi-Fi");
        page.locator("#pipelineId").selectOption(new SelectOption().setIndex(1));
        Locator owner = page.locator("#ownerId");
        if (owner.locator("option").count() > 1) {
            owner.selectOption(new SelectOption().setIndex(1));
        }
        page.locator("#crm-deal-form details summary").first().click();
        page.fill("#amount", "1500000.50");
        page.fill("#currency", "RUB");
        page.locator("#crm-deal-form button[type=submit]").dblclick();
        page.waitForURL(u -> u.matches(".*/crm/deals/\\d+.*"));
        assertEquals(1, db.queryForObject("select count(*) from crm_deal where name = ?", Integer.class, deal), "двойной клик создал дубль сделки");
        long dealId = db.queryForObject("select id from crm_deal where name = ?", Long.class, deal);

        // Канбан: перетащить сделку в соседнюю стадию
        long stageBefore = db.queryForObject("select stage_id from crm_deal where id = ?", Long.class, dealId);
        open("/crm/deals?board=true");
        Locator card = page.locator("[data-move*='/crm/deals/" + dealId + "/']").first();
        assertThat(card).isVisible();
        Locator target = page.locator("[data-stage-id][data-accept-stage=true]:not([data-stage-id='" + stageBefore + "'])").first();
        drag(card, target);
        page.waitForTimeout(1500);
        long stageAfter = db.queryForObject("select stage_id from crm_deal where id = ?", Long.class, dealId);
        assertNotEquals(stageBefore, stageAfter, "сделка не сменила стадию после перетаскивания");

        // Схема "Структура": добавить блок, сохранить, перезагрузить
        open("/crm/companies/" + companyId + "?tab=structure&edit=true");
        page.locator("#scheme-add-block").click();
        page.fill("#scheme-name", "Головной офис E2E");
        page.locator("#scheme-block-form button[type=submit]").click();
        page.locator("#scheme-save").click();
        page.waitForTimeout(800);
        assertThat(page.locator("#scheme-status")).not().containsText("Ошибка");
        page.reload();
        String json = db.queryForObject("select diagram_json from crm_company_map where company_id = ? and map_kind = 'STRUCTURE'",
                String.class, companyId);
        assertTrue(json.contains("Головной офис E2E"), "схема не сохранилась: " + json);

        // Карта ЛПР
        open("/crm/companies/" + companyId + "?tab=people&edit=true");
        page.locator("#scheme-add-block").click();
        page.fill("#scheme-name", "ЛПР Иванов");
        page.locator("#scheme-block-form button[type=submit]").click();
        page.locator("#scheme-save").click();
        page.waitForTimeout(800);
        String people = db.queryForObject("select diagram_json from crm_company_map where company_id = ? and map_kind = 'PEOPLE'",
                String.class, companyId);
        assertTrue(people.contains("ЛПР Иванов"), "карта ЛПР не сохранилась: " + people);
    }

    @Test
    void schemeBlockWithEmptyTitleIsNotSaved() {
        loginAs("sales");
        long companyId = createCompany("E2E Пустые поля " + System.nanoTime());
        open("/crm/companies/" + companyId + "?tab=structure&edit=true");
        page.locator("#scheme-add-block").click();
        page.fill("#scheme-name", "");
        page.locator("#scheme-block-form button[type=submit]").click();
        // Диалог не закрывается: название обязательно (пользователи просили разрешить пустые поля - это в бэклоге)
        assertThat(page.locator("#scheme-block-dialog")).isVisible();
        page.keyboard().press("Escape");
        assertResponsive("после отмены пустого блока");
    }

    @Test
    void rolesWithoutCrmGetForbiddenNotError() {
        for (String login : new String[] {"service", "rnd", "partner"}) {
            loginAs(login);
            var r = page.navigate(url("/crm/companies"));
            assertTrue(r.status() == 403 || r.status() == 404, login + " в CRM: " + r.status());
            r = page.navigate(url("/crm/deals/1"));
            assertTrue(r.status() == 403 || r.status() == 404, login + " в чужой сделке: " + r.status());
        }
    }
}
