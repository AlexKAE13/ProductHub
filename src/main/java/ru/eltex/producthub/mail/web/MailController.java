package ru.eltex.producthub.mail.web;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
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

import ru.eltex.producthub.mail.domain.MailTemplate;
import ru.eltex.producthub.mail.domain.MailTemplateForm;
import ru.eltex.producthub.mail.domain.MailText;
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

    public MailController(MailComposeService compose, MailTemplateService templates) {
        this.compose = compose;
        this.templates = templates;
    }

    @ModelAttribute("activeMenu")
    public String menu() {
        return "mail";
    }

    /** Вкладка "Почта" в тестовом режиме: ящик не подключен, письма-примеры живут в браузере (mail-client.js). */
    @GetMapping
    public String client(@AuthenticationPrincipal HubUserDetails user, Model model) {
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
        return "mail/compose :: deal";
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
