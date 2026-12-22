package ru.eltex.producthub.mail.web;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.mail.domain.MailBox.Account;
import ru.eltex.producthub.mail.domain.MailBox.AccountForm;
import ru.eltex.producthub.mail.domain.MailTemplate;
import ru.eltex.producthub.mail.domain.MailTemplateForm;
import ru.eltex.producthub.mail.domain.MailText;
import ru.eltex.producthub.mail.service.MailBoxService;
import ru.eltex.producthub.mail.service.MailComposeService;
import ru.eltex.producthub.mail.service.MailComposeService.DealRef;
import ru.eltex.producthub.mail.service.MailTemplateService;
import ru.eltex.producthub.security.HubUserDetails;

/** Письма из карточек CRM и шаблоны писем. */
@Controller
@RequestMapping("/mail")
public class MailController {

    private final MailComposeService compose;
    private final MailTemplateService templates;
    private final MailBoxService box;

    public MailController(MailComposeService compose, MailTemplateService templates, MailBoxService box) {
        this.box = box;
        this.compose = compose;
        this.templates = templates;
    }

    @ModelAttribute("activeMenu")
    public String menu() {
        return "mail";
    }

    /** Вкладка "Почта" в тестовом режиме: почтовый сервер не подключен. Письма загружает mail-client.js. */
    @GetMapping
    public String client(@AuthenticationPrincipal HubUserDetails user, Model model) {
        model.addAttribute("accounts", box.accounts(user));
        model.addAttribute("templates", templates.list(user));
        return "mail/client";
    }

    /** Блок "Письма" в карточке сделки. Загружается отдельным запросом и не замедляет карточку. */
    @GetMapping("/deals/{id}")
    public String deal(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        var deal = compose.deal(user, id);
        model.addAttribute("deal", deal);
        model.addAttribute("recipients", compose.recipients(user, deal.companyId()));
        model.addAttribute("templates", templates.list(user));
        model.addAttribute("talks", box.dealTalks(user, id));
        return "mail/compose :: deal";
    }

    /** Блок "Переписка" в карточке компании: письма из ящиков самого пользователя. */
    @GetMapping("/companies/{id}")
    public String company(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        model.addAttribute("talks", box.companyTalks(user, id));
        return "mail/compose :: company";
    }

    @GetMapping("/accounts")
    public String accounts(@AuthenticationPrincipal HubUserDetails user, @RequestParam(required = false) Long id,
                           @RequestParam(defaultValue = "false") boolean create, Model model) {
        List<Account> all = box.accounts(user);
        Account selected = create || all.isEmpty() ? null : id == null ? all.getFirst() : find(all, id);
        return accountPage(all, selected, selected == null ? new AccountForm("", "", user.getFullName())
                : new AccountForm(selected.name(), selected.email(), selected.signature()), model);
    }

    @PostMapping("/accounts")
    public String addAccount(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute("form") AccountForm form,
                             BindingResult errors, Model model) {
        if (errors.hasErrors()) {
            return accountPage(box.accounts(user), null, form, model);
        }
        box.saveAccount(user, null, form);
        return "redirect:/mail/accounts";
    }

    @PostMapping("/accounts/{id}")
    public String editAccount(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                              @Valid @ModelAttribute("form") AccountForm form, BindingResult errors, Model model) {
        if (errors.hasErrors()) {
            List<Account> all = box.accounts(user);
            return accountPage(all, find(all, id), form, model);
        }
        box.saveAccount(user, id, form);
        return "redirect:/mail/accounts?id=" + id;
    }

    @PostMapping("/accounts/{id}/delete")
    public String deleteAccount(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id) {
        box.deleteAccount(user, id);
        return "redirect:/mail/accounts";
    }

    private static Account find(List<Account> all, long id) {
        return all.stream().filter(a -> a.id() == id).findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static String accountPage(List<Account> all, Account selected, AccountForm form, Model model) {
        model.addAttribute("accounts", all);
        model.addAttribute("selected", selected);
        model.addAttribute("form", form);
        return "mail/accounts";
    }

    /** Содержимое окна "Новое письмо". */
    @GetMapping("/compose")
    public String compose(@AuthenticationPrincipal HubUserDetails user, @RequestParam long company, @RequestParam long contact,
                          @RequestParam(required = false) Long deal, Model model) {
        List<DealRef> deals = compose.activeDeals(user, company);
        Long chosen = deal;
        if (deal != null) {
            var current = compose.deal(user, deal);
            if (deals.stream().noneMatch(d -> d.id() == deal)) {
                deals = new java.util.ArrayList<>(deals);
                deals.add(new DealRef(current.id(), current.name()));
            }
        } else if (deals.size() == 1) {
            chosen = deals.getFirst().id();
        }
        model.addAttribute("text", compose.text(user, company, contact, chosen, null));
        model.addAttribute("recipients", compose.recipients(user, company));
        model.addAttribute("company", company);
        model.addAttribute("contact", contact);
        model.addAttribute("deals", deals);
        model.addAttribute("deal", chosen);
        model.addAttribute("templates", templates.list(user));
        return "mail/compose :: dialog";
    }

    @GetMapping("/text")
    public ResponseEntity<MailText> text(@AuthenticationPrincipal HubUserDetails user, @RequestParam long company,
                                         @RequestParam long contact, @RequestParam(required = false) Long deal,
                                         @RequestParam(required = false) Long template) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(compose.text(user, company, contact, deal, template));
    }

    @GetMapping("/templates")
    public String templates(@AuthenticationPrincipal HubUserDetails user, @RequestParam(required = false) Long id,
                            @RequestParam(defaultValue = "false") boolean create, Model model) {
        List<MailTemplate> all = templates.list(user);
        MailTemplate selected = create ? null : id != null ? templates.get(user, id) : all.isEmpty() ? null : all.getFirst();
        return page(user, all, selected, selected == null ? new MailTemplateForm("", "", "", false)
                : new MailTemplateForm(selected.name(), selected.subject(), selected.body(), selected.shared()), model);
    }

    @PostMapping("/templates")
    public String add(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute("form") MailTemplateForm form,
                      BindingResult errors, Model model) {
        if (errors.hasErrors()) {
            return page(user, templates.list(user), null, form, model);
        }
        templates.add(user, form);
        return "redirect:/mail/templates";
    }

    @PostMapping("/templates/{id}")
    public String edit(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                       @Valid @ModelAttribute("form") MailTemplateForm form, BindingResult errors, Model model) {
        MailTemplate selected = templates.get(user, id);
        if (errors.hasErrors()) {
            return page(user, templates.list(user), selected, form, model);
        }
        templates.edit(user, id, form);
        return "redirect:/mail/templates?id=" + id;
    }

    @PostMapping("/templates/{id}/delete")
    public String delete(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id) {
        templates.delete(user, id);
        return "redirect:/mail/templates";
    }

    private String page(HubUserDetails user, List<MailTemplate> all, MailTemplate selected, MailTemplateForm form, Model model) {
        boolean lead = templates.canEditShared(user);
        model.addAttribute("form", form);
        model.addAttribute("templates", all);
        model.addAttribute("selected", selected);
        model.addAttribute("lead", lead);
        model.addAttribute("canEdit", selected == null || !selected.shared() || lead);
        model.addAttribute("marks", List.of(MailText.NAME, MailText.COMPANY, MailText.DEAL, MailText.SIGNATURE));
        return "mail/templates";
    }
}
