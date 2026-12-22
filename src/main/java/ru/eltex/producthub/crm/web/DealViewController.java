package ru.eltex.producthub.crm.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.eltex.producthub.crm.domain.DealForms.Filter;
import ru.eltex.producthub.crm.service.CrmRuleException;
import ru.eltex.producthub.crm.service.DealExportService;
import ru.eltex.producthub.crm.service.DealService;
import ru.eltex.producthub.crm.service.SavedViewService;
import ru.eltex.producthub.security.HubUserDetails;

/** Реестр сделок как личный инструмент: выгрузка в Excel и сохраненные виды. */
@Controller
@RequestMapping("/crm/deals")
public class DealViewController {

    private final DealService deals;
    private final DealExportService export;
    private final SavedViewService views;

    public DealViewController(DealService deals, DealExportService export, SavedViewService views) {
        this.deals = deals;
        this.export = export;
        this.views = views;
    }

    @GetMapping("/export")
    public void export(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute Filter filter,
                       HttpServletResponse response) throws IOException {
        var data = export.load(user, deals.withScope(user, filter));
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename("Сделки " + LocalDate.now() + ".xlsx", StandardCharsets.UTF_8).build().toString());
        export.write(data, response.getOutputStream());
    }

    @PostMapping("/views")
    public String save(@AuthenticationPrincipal HubUserDetails user, @RequestParam String name, @RequestParam String address,
                       RedirectAttributes redirect) {
        String query = DealRegistryUi.viewAddress(address);
        try {
            views.save(user, name, query);
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("error", error.code());
        }
        return "redirect:" + (query == null ? DealRegistryUi.DEALS : query);
    }

    @PostMapping("/views/{view}/remove")
    public String remove(@AuthenticationPrincipal HubUserDetails user, @PathVariable long view, @RequestParam String address) {
        views.remove(user, view);
        String query = DealRegistryUi.viewAddress(address);
        return "redirect:" + (query == null ? DealRegistryUi.DEALS : query);
    }
}
