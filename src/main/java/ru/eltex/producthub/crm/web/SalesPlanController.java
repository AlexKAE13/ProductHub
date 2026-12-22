package ru.eltex.producthub.crm.web;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.eltex.producthub.crm.service.CrmRuleException;
import ru.eltex.producthub.crm.service.SalesPlanService;
import ru.eltex.producthub.crm.service.SalesPlanService.Period;
import ru.eltex.producthub.security.HubUserDetails;

/** План продаж: план, факт и прогноз за месяц или квартал, ввод плана руководителем. */
@Controller
@RequestMapping("/crm/plan")
public class SalesPlanController {

    private final SalesPlanService service;

    public SalesPlanController(SalesPlanService service) {
        this.service = service;
    }

    @GetMapping
    public String page(@AuthenticationPrincipal HubUserDetails user, @RequestParam(required = false) Integer year,
                       @RequestParam(required = false) Integer month, @RequestParam(defaultValue = "month") String period,
                       Model model) {
        YearMonth current = service.currentMonth();
        Period selected = new Period(month(year, month, current), "quarter".equals(period));
        model.addAttribute("view", service.view(user, selected));
        // План вводится по месяцам, в квартале только итоги
        model.addAttribute("canEdit", !selected.quarter() && service.canEditPlan(user));
        model.addAttribute("ym", selected.month());
        model.addAttribute("prev", selected.shift(-1).month());
        model.addAttribute("next", selected.shift(1).month());
        model.addAttribute("current", current);
        return "crm/plan";
    }

    @PostMapping
    public String save(@AuthenticationPrincipal HubUserDetails user, @RequestParam int year, @RequestParam int month,
                       @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        YearMonth ym = month(year, month, service.currentMonth());
        try {
            for (var e : params.entrySet()) {
                if (e.getKey().startsWith("plan_")) {
                    service.setPlan(user, Long.parseLong(e.getKey().substring(5)), ym, amount(e.getValue()));
                }
            }
            String rate = params.get("usdRate");
            if (rate != null && !rate.isBlank()) {
                service.setUsdRate(user, amount(rate));
            }
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("error", error.code());
        } catch (NumberFormatException error) {
            redirect.addFlashAttribute("error", "crm.plan.error.amount");
        }
        return "redirect:/crm/plan?year=" + ym.getYear() + "&month=" + ym.getMonthValue();
    }

    private static BigDecimal amount(String text) {
        return text == null || text.isBlank() ? null : new BigDecimal(text.trim().replace(',', '.').replace(" ", ""));
    }

    private static YearMonth month(Integer year, Integer month, YearMonth fallback) {
        try {
            return year == null || month == null || year < 2000 || year > 2100 ? fallback : YearMonth.of(year, month);
        } catch (java.time.DateTimeException e) {
            return fallback;
        }
    }
}
