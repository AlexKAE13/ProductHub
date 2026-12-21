package ru.eltex.producthub.crm.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

import ru.eltex.producthub.crm.service.DealService;
import ru.eltex.producthub.security.HubUserDetails;

/** Страница линейки продуктов в CRM: сделки линейки и сумма с учетом долей. */
@Controller
@RequestMapping("/crm/lines")
public class CrmLineController {

    private final DealService service;

    public CrmLineController(DealService service) {
        this.service = service;
    }

    @ModelAttribute("activeMenu")
    public String menu() {
        return "crm";
    }

    @GetMapping("/{id}")
    public String line(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        model.addAttribute("view", service.lineView(user, id));
        return "crm/lines/line";
    }
}
