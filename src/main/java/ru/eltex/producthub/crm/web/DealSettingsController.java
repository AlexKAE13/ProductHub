package ru.eltex.producthub.crm.web;

import jakarta.validation.Valid;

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
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.eltex.producthub.crm.domain.DealData.Outcome;
import ru.eltex.producthub.crm.domain.DealData.State;
import ru.eltex.producthub.crm.domain.DealForms.MarketingForm;
import ru.eltex.producthub.crm.domain.DealForms.PortalStatusForm;
import ru.eltex.producthub.crm.repo.DealExtrasRepository.Kind;
import ru.eltex.producthub.crm.repo.DealExtrasRepository.MarketingTarget;
import ru.eltex.producthub.crm.service.CrmAccess;
import ru.eltex.producthub.crm.service.CrmRuleException;
import ru.eltex.producthub.crm.service.DealDictionaryService;
import ru.eltex.producthub.crm.service.MarketingEventService;
import ru.eltex.producthub.crm.service.PortalStatusService;
import ru.eltex.producthub.security.HubUserDetails;

/** Справочники вокруг сделки: роли и типы цены, статусы портала, мероприятия. */
@Controller
@RequestMapping("/crm")
public class DealSettingsController {

    private final DealDictionaryService dictionary;
    private final PortalStatusService statuses;
    private final MarketingEventService marketing;
    private final CrmAccess access;

    public DealSettingsController(DealDictionaryService dictionary, PortalStatusService statuses, MarketingEventService marketing,
                                  CrmAccess access) {
        this.dictionary = dictionary;
        this.statuses = statuses;
        this.marketing = marketing;
        this.access = access;
    }

    @ModelAttribute("activeMenu")
    public String menu() {
        return "crm";
    }

    @GetMapping("/deal-dictionaries")
    public String dictionaries(@AuthenticationPrincipal HubUserDetails user, Model model) {
        model.addAttribute("roles", dictionary.all(user, Kind.TEAM_ROLE));
        model.addAttribute("priceTypes", dictionary.all(user, Kind.PRICE_TYPE));
        model.addAttribute("leading", access.require(user).leading());
        return "crm/deals/dictionaries";
    }

    @PostMapping("/deal-dictionaries/{kind}")
    public String addValue(@AuthenticationPrincipal HubUserDetails user, @PathVariable Kind kind, @RequestParam String name,
                           RedirectAttributes redirect) {
        return act("/crm/deal-dictionaries", redirect, null, () -> dictionary.add(user, kind, name));
    }

    @PostMapping("/deal-dictionaries/{kind}/{id}/active")
    public String showValue(@AuthenticationPrincipal HubUserDetails user, @PathVariable Kind kind, @PathVariable long id,
                            @RequestParam boolean active, RedirectAttributes redirect) {
        return act("/crm/deal-dictionaries", redirect, null, () -> dictionary.setActive(user, kind, id, active));
    }

    @GetMapping("/portal-statuses")
    public String portalStatuses(@AuthenticationPrincipal HubUserDetails user, Model model) {
        model.addAttribute("data", statuses.page(user));
        model.addAttribute("states", State.values());
        model.addAttribute("outcomes", Outcome.values());
        return "crm/deals/portal-statuses";
    }

    @PostMapping("/portal-statuses")
    public String addStatus(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute PortalStatusForm form,
                            BindingResult validation, RedirectAttributes redirect) {
        return act("/crm/portal-statuses", redirect, validation, () -> statuses.save(user, null, form));
    }

    @PostMapping("/portal-statuses/{id}")
    public String editStatus(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                             @Valid @ModelAttribute PortalStatusForm form, BindingResult validation, RedirectAttributes redirect) {
        return act("/crm/portal-statuses", redirect, validation, () -> statuses.save(user, id, form));
    }

    @PostMapping("/portal-statuses/{id}/remove")
    public String removeStatus(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, RedirectAttributes redirect) {
        return act("/crm/portal-statuses", redirect, null, () -> statuses.remove(user, id));
    }

    @GetMapping("/events")
    public String events(@AuthenticationPrincipal HubUserDetails user, Model model) {
        model.addAttribute("events", marketing.all(user));
        model.addAttribute("leading", access.require(user).leading());
        return "crm/deals/events";
    }

    @PostMapping("/events")
    public String addEvent(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute MarketingForm form,
                           BindingResult validation, RedirectAttributes redirect) {
        return act("/crm/events", redirect, validation, () -> marketing.add(user, form));
    }

    @PostMapping("/events/{id}/active")
    public String showEvent(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam boolean active,
                            RedirectAttributes redirect) {
        return act("/crm/events", redirect, null, () -> marketing.setActive(user, id, active));
    }

    @PostMapping("/companies/{id}/marketing")
    public String linkCompany(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam long event,
                              RedirectAttributes redirect) {
        return act("/crm/companies/" + id + "#marketing", redirect, null,
                () -> marketing.link(user, MarketingTarget.COMPANY, id, event));
    }

    @PostMapping("/companies/{id}/marketing/{event}/remove")
    public String unlinkCompany(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long event,
                                RedirectAttributes redirect) {
        return act("/crm/companies/" + id + "#marketing", redirect, null,
                () -> marketing.unlink(user, MarketingTarget.COMPANY, id, event));
    }

    private String act(String address, RedirectAttributes redirect, BindingResult validation, Runnable action) {
        if (validation != null && validation.hasErrors()) {
            redirect.addFlashAttribute("error", "crm.error.fields");
            return "redirect:" + address;
        }
        try {
            action.run();
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("error", error.code());
        }
        return "redirect:" + address;
    }
}
