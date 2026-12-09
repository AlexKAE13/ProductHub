package ru.eltex.producthub.qa.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import ru.eltex.producthub.common.FormValidationException;
import ru.eltex.producthub.qa.domain.BattlecardRequest;
import ru.eltex.producthub.qa.service.BattlecardRequestService;
import ru.eltex.producthub.security.HubUserDetails;

/** Заявки на battle card из блока сравнений карточки SKU (HTMX): каждое действие возвращает обновленный список. */
@Controller
public class BattlecardRequestController {

    private final BattlecardRequestService service;

    public BattlecardRequestController(BattlecardRequestService service) {
        this.service = service;
    }

    @PostMapping("/skus/{skuId}/battlecard-requests")
    public String create(@PathVariable Long skuId, @RequestParam(required = false) String vendor,
                         @RequestParam(required = false) String model, @RequestParam(required = false) String comment,
                         @AuthenticationPrincipal HubUserDetails user, Model ui) {
        try {
            service.create(skuId, vendor, model, comment, user);
            ui.addAttribute("bcrMessage", "bcRequest.sent");
        } catch (FormValidationException e) {
            ui.addAttribute("bcrError", e.getErrors().values().iterator().next());
            ui.addAttribute("bcrVendor", vendor);
            ui.addAttribute("bcrModel", model);
            ui.addAttribute("bcrComment", comment);
        }
        ui.addAttribute("bcr", service.forSku(skuId, user));
        return "qa/battlecard :: requests";
    }

    @PostMapping("/battlecard-requests/{id}/done")
    public String done(@PathVariable Long id, @RequestParam(required = false) String resolution,
                       @AuthenticationPrincipal HubUserDetails user, Model ui) {
        return resolve(id, true, resolution, user, ui);
    }

    @PostMapping("/battlecard-requests/{id}/reject")
    public String reject(@PathVariable Long id, @RequestParam(required = false) String resolution,
                         @AuthenticationPrincipal HubUserDetails user, Model ui) {
        return resolve(id, false, resolution, user, ui);
    }

    private String resolve(Long id, boolean done, String resolution, HubUserDetails user, Model ui) {
        BattlecardRequest r = service.get(id);
        try {
            service.resolve(id, done, resolution, user);
            ui.addAttribute("bcrMessage", done ? "bcRequest.doneMsg" : "bcRequest.rejectedMsg");
        } catch (FormValidationException e) {
            ui.addAttribute("bcrError", e.getErrors().values().iterator().next());
        }
        ui.addAttribute("bcr", service.forSku(r.getSkuId(), user));
        return "qa/battlecard :: requests";
    }
}
