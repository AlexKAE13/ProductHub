package ru.eltex.producthub.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.microsoft.playwright.options.AriaRole;

/** Подписка на сделку, тосты, колокольчик уведомлений и переход по уведомлению. */
class NotificationsE2eTest extends E2eBase {

    @Autowired
    JdbcTemplate db;

    @Test
    void subscriberSeesBellNotificationAfterColleagueChangesDeal() {
        long deal = db.queryForObject("select id from crm_deal where legacy_number = 'DEMO-1042'", Long.class);
        String name = db.queryForObject("select name from crm_deal where id = ?", String.class, deal);
        db.update("delete from notification_subscription where object_type = 'CRM_DEAL' and object_id = ?", deal);

        // Менеджер подписывается на сделку: кнопка меняется без перезагрузки, появляется тост
        loginAs("sales");
        open("/crm/deals/" + deal);
        page.locator(".notify-follow button").click();
        assertThat(page.locator(".notify-follow button")).hasAttribute("aria-pressed", "true");
        assertThat(page.locator("#hub-toasts .hub-toast")).containsText("Вы подписались");

        // Руководитель меняет флажок сделки: после сохранения формы тоже тост
        loginAs("head");
        open("/crm/deals/" + deal);
        String current = db.queryForObject("select flag from crm_deal where id = ?", String.class, deal);
        page.locator(".crm-flag-form select[name=flag]").selectOption("RED".equals(current) ? "YELLOW" : "RED");
        page.locator(".crm-flag-form button[type=submit]").click();
        page.waitForURL("**/crm/deals/" + deal + "**");
        assertThat(page.locator("#hub-toasts .hub-toast")).containsText("Сохранено");

        // Менеджер видит счетчик, открывает колокольчик, Esc закрывает, переход ведет в сделку
        loginAs("sales");
        open("/catalog");
        assertThat(page.locator("#notifBadge .badge")).isVisible();
        page.locator("#notifBell").click();
        assertThat(page.locator("#notifPanel")).isVisible();
        assertThat(page.locator("#notifPanel")).containsText(name);
        page.keyboard().press("Escape");
        assertThat(page.locator("#notifPanel")).isHidden();
        page.locator("#notifBell").click();
        page.locator("#notifPanel .notif-item a").filter(new com.microsoft.playwright.Locator.FilterOptions().setHasText(name)).first().click();
        page.waitForURL("**/crm/deals/" + deal);
        assertThat(page.getByRole(AriaRole.HEADING, new com.microsoft.playwright.Page.GetByRoleOptions().setName(name))).isVisible();

        // Уведомление прочитано: счетчик пропал, в списке оно осталось
        open("/notifications");
        assertThat(page.locator("#notifBadge .badge")).hasCount(0);
        assertThat(page.locator("main .notif-list")).containsText(name);
    }
}
