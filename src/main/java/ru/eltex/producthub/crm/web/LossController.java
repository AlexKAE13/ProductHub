package ru.eltex.producthub.crm.web;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.eltex.producthub.crm.repo.LossRepository.Kind;
import ru.eltex.producthub.crm.service.CrmRuleException;
import ru.eltex.producthub.crm.service.LossService;
import ru.eltex.producthub.security.HubUserDetails;

/** Отчет по причинам проигрыша и конкурентам; справочники правит руководитель. */
@Controller
@RequestMapping("/crm/losses")
public class LossController {

    private final LossService losses;

    public LossController(LossService losses) {
        this.losses = losses;
    }

    @ModelAttribute("activeMenu")
    public String menu() {
        return "crm";
    }

    @GetMapping("/report")
    public String report(@AuthenticationPrincipal HubUserDetails user,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                         Model model) {
        model.addAttribute("reasons", losses.report(user, Kind.REASON, from, through));
        model.addAttribute("competitors", losses.report(user, Kind.COMPETITOR, from, through));
        model.addAttribute("from", from);
        model.addAttribute("through", through);
        model.addAttribute("canEdit", losses.canEdit(user));
        return "crm/losses/report";
    }

    @GetMapping("/settings")
    public String settings(@AuthenticationPrincipal HubUserDetails user, Model model) {
        model.addAttribute("reasons", losses.all(user, Kind.REASON));
        model.addAttribute("competitors", losses.all(user, Kind.COMPETITOR));
        return "crm/losses/settings";
    }

    @PostMapping("/{kind}")
    public String add(@AuthenticationPrincipal HubUserDetails user, @PathVariable Kind kind, @RequestParam String name,
                      RedirectAttributes redirect) {
        return act(redirect, () -> losses.add(user, kind, name));
    }

    @PostMapping("/{kind}/{id}/active")
    public String active(@AuthenticationPrincipal HubUserDetails user, @PathVariable Kind kind, @PathVariable long id,
                         @RequestParam boolean active, RedirectAttributes redirect) {
        return act(redirect, () -> losses.setActive(user, kind, id, active));
    }

    private static String act(RedirectAttributes redirect, Runnable action) {
        try {
            action.run();
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("error", error.code());
        }
        return "redirect:/crm/losses/settings";
    }
}
