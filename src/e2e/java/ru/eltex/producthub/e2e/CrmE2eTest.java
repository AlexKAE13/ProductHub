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
        // У руководителя поле - ввод со списком, у менеджера - выбор из справочника.
        if ("select".equals(page.locator("#region").evaluate("e => e.tagName.toLowerCase()"))) {
            page.selectOption("#region", "Сибирь");
        } else {
            page.fill("#region", "Сибирь");
        }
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

    /** Колонки применяются, хотя рядом в той же панели лежит форма сохранения вида; вид возвращает их обратно. */
    @Test
    void dealColumnsAreSavedAsPersonalView() {
        loginAs("sales");
        open("/crm/deals");
        page.locator("summary[title='Колонки']").click();
        page.locator(".crm-column-panel label:has-text('Приоритет')").click();
        page.locator(".crm-column-panel button").click();
        page.waitForURL("**cols=PRIORITY**");
        page.locator("summary[title='Мои виды']").click();
        page.fill("input[form=deal-view-save]", "Мой вид");
        page.locator("button[form=deal-view-save]").click();
        page.waitForLoadState();
        open("/crm/deals");
        assertEquals(0, page.locator("th:has-text('Приоритет')").count());
        page.locator("summary[title='Мои виды']").click();
        page.locator(".crm-view-panel a:has-text('Мой вид')").click();
        page.waitForURL("**cols=PRIORITY**");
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
    void schemeBlockMayStayWithoutTypeAndTitleAndDropCreatesLink() {
        loginAs("sales");
        String name = "E2E Нестле " + System.nanoTime();
        long companyId = createCompany(name);
        open("/crm/companies/" + companyId + "?tab=structure&edit=true");
        Locator head = page.locator("#scheme-canvas [data-block][aria-label^='" + name + "']");
        assertThat(head).isVisible();

        // Комментарий №3: блок без типа и без названия сохраняется, на поле виден как "Без названия"
        page.locator("#scheme-add-block").click();
        assertEquals("", page.locator("#scheme-kind").inputValue(), "тип нового блока по умолчанию не выбран");
        page.locator("#scheme-block-form button[type=submit]").click();
        assertThat(page.locator("#scheme-block-dialog")).isHidden();
        assertThat(page.locator("#scheme-canvas [data-block][aria-label='Без названия']")).hasCount(1);

        // Комментарий №13: блок, перенесенный на другой блок, связывается с ним сам и встает под ним
        page.locator("#scheme-add-block").click();
        page.fill("#scheme-name", "СФО");
        page.locator("#scheme-block-form button[type=submit]").click();
        Locator child = page.locator("#scheme-canvas [data-block][aria-label='СФО']");
        assertThat(child).isVisible();
        String childId = child.getAttribute("data-block");
        drag(child, head);
        assertThat(page.locator("#scheme-status")).containsText("Связь добавлена");
        assertThat(page.locator("#scheme-canvas [data-link][aria-label='" + name + " → СФО']")).hasCount(1);
        double headBottom = head.boundingBox().y + head.boundingBox().height;
        assertTrue(page.locator("#scheme-canvas [data-block][aria-label='СФО']").boundingBox().y > headBottom,
                "блок встал под тем, к которому его поднесли");

        // Повторный перенос не плодит дубли
        drag(page.locator("#scheme-canvas [data-block][aria-label='СФО']"), head);
        assertThat(page.locator("#scheme-canvas [data-link][aria-label='" + name + " → СФО']")).hasCount(1);

        page.locator("#scheme-save").click();
        assertThat(page.locator("#scheme-storage-status")).hasText("Изменения сохранены");
        String json = db.queryForObject("select diagram_json from crm_company_map where company_id = ? and map_kind = 'STRUCTURE'",
                String.class, companyId);
        assertTrue(json.contains("\"kind\":\"\",\"title\":\"\""), "пустой блок не сохранился: " + json);
        assertTrue(json.contains("\"from\":\"1\",\"to\":\"" + childId + "\""), "связь не сохранилась: " + json);
        page.reload();
        assertThat(page.locator("#scheme-canvas [data-link][aria-label='" + name + " → СФО']")).hasCount(1);
        assertResponsive("после автосвязи");
    }

    @Test
    void schemeFieldPansWithLeftMouseButton() {
        loginAs("sales");
        long companyId = createCompany("E2E Панорама " + System.nanoTime());
        // Комментарий №12 был на просмотре схемы, без режима правки
        open("/crm/companies/" + companyId + "?tab=structure");
        assertThat(page.locator("#scheme-canvas [data-block]").first()).isVisible();
        for (int i = 0; i < 3; i++) {
            page.locator("[data-zoom=in]").click();
        }
        Locator viewport = page.locator("#scheme-viewport");
        viewport.evaluate("v => v.scrollTo(v.scrollWidth, v.scrollHeight)");
        double[] point = emptyPoint();
        int left = ((Number) viewport.evaluate("v => v.scrollLeft")).intValue();
        int top = ((Number) viewport.evaluate("v => v.scrollTop")).intValue();
        assertTrue(left > 0 || top > 0, "после увеличения поле должно прокручиваться");
        page.mouse().move(point[0], point[1]);
        page.mouse().down();
        page.mouse().move(point[0] + 120, point[1] + 80, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(8));
        page.mouse().up();
        int movedLeft = ((Number) viewport.evaluate("v => v.scrollLeft")).intValue();
        int movedTop = ((Number) viewport.evaluate("v => v.scrollTop")).intValue();
        assertTrue(movedLeft < left || movedTop < top,
                "поле не сдвинулось: было " + left + "," + top + ", стало " + movedLeft + "," + movedTop);
        assertThat(page.locator("#scheme-view-dialog")).isHidden();
        // и строго по горизонтали влево-вправо
        int before = ((Number) viewport.evaluate("v => v.scrollLeft")).intValue();
        page.mouse().move(point[0], point[1]);
        page.mouse().down();
        page.mouse().move(point[0] + 60, point[1], new com.microsoft.playwright.Mouse.MoveOptions().setSteps(6));
        page.mouse().up();
        int after = ((Number) viewport.evaluate("v => v.scrollLeft")).intValue();
        assertTrue(after < before || before == 0, "горизонтальный сдвиг: " + before + " -> " + after);
    }

    /** Точка внутри поля схемы, где нет ни блока, ни стрелки. */
    private double[] emptyPoint() {
        Object found = page.evaluate("""
                () => {
                  const r = document.getElementById('scheme-viewport').getBoundingClientRect();
                  for (let y = r.top + 20; y < r.top + r.height - 30; y += 15)
                    for (let x = r.left + 20; x < r.left + r.width - 30; x += 15) {
                      const e = document.elementFromPoint(x, y);
                      if (e && e.closest('#scheme-viewport') && !e.closest('[data-block],[data-link],[data-link-label]')) return [x, y];
                    }
                  return null;
                }""");
        assertTrue(found instanceof java.util.List<?>, "на поле нет пустого места");
        var list = (java.util.List<?>) found;
        return new double[] {((Number) list.get(0)).doubleValue(), ((Number) list.get(1)).doubleValue()};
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

    /**
     * U-06, поиск CRM ("Нестле"): пока ответ на новый запрос не пришел, прежнее "ничего не найдено" помечено
     * как устаревшее, а запоздавший ответ на старый запрос не перекрывает ответ на новый.
     */
    @Test
    void companySearchShowsLatestAnswerAndMarksStaleResult() {
        loginAs("sales");
        open("/crm/companies");
        // Ответ на запрос без совпадений задерживается: он придет позже ответа на следующий запрос
        java.util.List<com.microsoft.playwright.Route> held = new java.util.ArrayList<>();
        page.route("**/crm/companies?*q=zzqq*", held::add);
        Locator results = page.locator("#crm-company-results");
        Locator query = page.locator("#crm-company-query");
        query.pressSequentially("zzqq", new Locator.PressSequentiallyOptions().setDelay(20));
        // Сразу после ввода прежний результат помечен как загружаемый
        assertThat(results).hasAttribute("aria-busy", "true");
        assertThat(page.locator("#crm-company-results .es-loading")).isVisible();
        page.waitForTimeout(400);
        query.fill("Северный");
        assertThat(results).containsText("Северный Контур");
        // Запоздавший ответ на "zzqq" не должен заменить найденную компанию на "ничего не найдено"
        for (var route : held) {
            try {
                route.resume();
            } catch (com.microsoft.playwright.PlaywrightException ignored) {
                // запрос уже отменен страницей - это тоже правильное поведение
            }
        }
        page.waitForTimeout(1000);
        assertThat(page.locator("#crm-company-results")).containsText("Северный Контур");
        assertThat(page.locator("#crm-company-results [data-empty]")).hasCount(0);
        assertThat(page.locator("#crm-company-results")).not().hasAttribute("aria-busy", "true");

        // Запрос без совпадений - отдельное состояние "nomatch" с кнопкой сброса поиска
        page.unrouteAll();
        query.fill("zzqqxx");
        assertThat(page.locator("#crm-company-results [data-empty=nomatch]")).isVisible();
        assertThat(page.locator("#crm-company-results [data-empty=nomatch] a.btn")).hasAttribute("href", "/crm/companies");
    }
}
