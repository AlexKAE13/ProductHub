package ru.eltex.producthub.crm.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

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

import ru.eltex.producthub.crm.domain.DealData.RequiredField;
import ru.eltex.producthub.crm.domain.DealData.RuleAssignee;
import ru.eltex.producthub.crm.domain.DealForms.RuleForm;
import ru.eltex.producthub.crm.domain.DealForms.StageForm;
import ru.eltex.producthub.crm.service.CrmRuleException;
import ru.eltex.producthub.crm.service.DealPipelineService;
import ru.eltex.producthub.crm.service.DealService;
import ru.eltex.producthub.security.HubUserDetails;

@Controller
@RequestMapping("/crm/pipelines")
public class DealPipelineController {

    private static final String BASE = "/crm/pipelines";
    private final DealPipelineService pipelines;
    private final DealService deals;

    public DealPipelineController(DealPipelineService pipelines, DealService deals) {
        this.pipelines = pipelines;
        this.deals = deals;
    }

    @ModelAttribute("activeMenu")
    public String menu() {
        return "crm";
    }

    @GetMapping
    public String list(@AuthenticationPrincipal HubUserDetails user, Model model) {
        model.addAttribute("pipelines", pipelines.settings(user));
        return "crm/deals/pipelines";
    }

    @PostMapping
    public String create(@AuthenticationPrincipal HubUserDetails user, @RequestParam @NotBlank @Size(max = 120) String name,
                         RedirectAttributes redirect) {
        try {
            return redirect(pipelines.create(user, name));
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("error", error.code());
            return "redirect:" + BASE;
        }
    }

    @GetMapping("/{id}")
    public String draft(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        model.addAttribute("draft", pipelines.draft(user, id));
        model.addAttribute("requirements", RequiredField.values());
        model.addAttribute("assignees", RuleAssignee.values());
        return "crm/deals/pipeline";
    }

    @PostMapping("/{id}/stages")
    public String addStage(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                           @Valid @ModelAttribute StageForm form, BindingResult validation, RedirectAttributes redirect) {
        return validated(user, id, validation, redirect, () -> pipelines.addStage(user, id, form));
    }

    @PostMapping("/{id}/stages/{stage}")
    public String editStage(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long stage,
                            @Valid @ModelAttribute StageForm form, BindingResult validation, RedirectAttributes redirect) {
        return validated(user, id, validation, redirect, () -> pipelines.editStage(user, id, stage, form));
    }

    @PostMapping("/{id}/stages/{stage}/move")
    public String moveStage(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long stage,
                            @RequestParam long revision, @RequestParam boolean up, RedirectAttributes redirect) {
        return action(id, redirect, () -> pipelines.moveStage(user, id, stage, revision, up));
    }

    @PostMapping("/{id}/rules")
    public String rule(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                       @Valid @ModelAttribute RuleForm form, BindingResult validation, RedirectAttributes redirect) {
        return validated(user, id, validation, redirect, () -> pipelines.rule(user, id, form));
    }

    @PostMapping("/{id}/rules/remove")
    public String remove(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                         @RequestParam long revision, @RequestParam long from, @RequestParam long to, RedirectAttributes redirect) {
        return action(id, redirect, () -> pipelines.removeRule(user, id, revision, from, to));
    }

    @PostMapping("/{id}/preview")
    public String preview(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                          @RequestParam @Pattern(regexp = "(?i)(CRM-)?[0-9]{1,18}") String number,
                          @RequestParam long stage, RedirectAttributes redirect) {
        long dealId = Long.parseLong(number.replaceFirst("(?i)^CRM-", ""));
        return action(id, redirect, () -> redirect.addFlashAttribute("transitionPreview", deals.preview(user, id, dealId, stage)));
    }

    @PostMapping("/{id}/publish")
    public String publish(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                          @RequestParam long revision, RedirectAttributes redirect) {
        return action(id, redirect, () -> pipelines.publish(user, id, revision));
    }

    private String validated(HubUserDetails user, long id, BindingResult validation, RedirectAttributes redirect, Runnable operation) {
        if (validation.hasErrors()) {
            pipelines.draft(user, id);
            redirect.addFlashAttribute("error", "crm.error.fields");
            return redirect(id);
        }
        return action(id, redirect, operation);
    }

    private static String action(long id, RedirectAttributes redirect, Runnable operation) {
        try {
            operation.run();
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("error", error.code());
        }
        return redirect(id);
    }

    private static String redirect(long id) {
        return "redirect:" + BASE + "/" + id;
    }
}
