package ru.eltex.producthub.crm.web;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.Valid;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.eltex.producthub.crm.domain.CrmData.Company;
import ru.eltex.producthub.crm.domain.CrmData.SiteKind;
import ru.eltex.producthub.crm.domain.CrmForms.AssignmentForm;
import ru.eltex.producthub.crm.domain.CrmForms.CompanyForm;
import ru.eltex.producthub.crm.domain.CrmForms.ContactForm;
import ru.eltex.producthub.crm.domain.CrmForms.Filter;
import ru.eltex.producthub.crm.domain.CrmForms.FlagsForm;
import ru.eltex.producthub.crm.domain.CrmForms.LegalForm;
import ru.eltex.producthub.crm.domain.CrmForms.ProfileForm;
import ru.eltex.producthub.crm.domain.CrmForms.SiteForm;
import ru.eltex.producthub.crm.repo.DealExtrasRepository.MarketingTarget;
import ru.eltex.producthub.crm.service.CompanyMapService;
import ru.eltex.producthub.crm.service.CrmAccess;
import ru.eltex.producthub.crm.service.CrmCompanyService;
import ru.eltex.producthub.crm.service.CrmRuleException;
import ru.eltex.producthub.crm.service.MarketingEventService;
import ru.eltex.producthub.security.HubUserDetails;

@Controller
@RequestMapping("/crm")
public class CrmController {

    private static final String COMPANIES = "/crm/companies";
    private final CrmCompanyService companies;
    private final CrmAccess access;
    private final CompanyMapService maps;
    private final MarketingEventService marketing;

    public CrmController(CrmCompanyService companies, CrmAccess access, CompanyMapService maps, MarketingEventService marketing) {
        this.marketing = marketing;
        this.companies = companies;
        this.access = access;
        this.maps = maps;
    }

    @ModelAttribute("activeMenu")
    public String menu() {
        return "crm";
    }

    @ModelAttribute("registryReturn")
    public String registryReturn(@RequestParam(name = "from", required = false) String from) {
        if (from == null || from.length() > 4096) {
            return null;
        }
        try {
            URI target = URI.create(from);
            return !target.isAbsolute() && target.getRawAuthority() == null && target.getRawFragment() == null
                    && COMPANIES.equals(target.getRawPath()) && target.getRawQuery() != null ? from : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    @GetMapping({"", "/companies"})
    public String list(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute("filter") Filter filter,
                       BindingResult result, @RequestParam(defaultValue = "0") int page,
                       @RequestParam(defaultValue = "false") boolean descending,
                       @RequestHeader(name = "HX-Request", defaultValue = "false") boolean partial, Model model) {
        boolean leading = access.require(user).leading();
        model.addAttribute("descending", descending);
        model.addAttribute("filterError", result.hasErrors());
        if (!result.hasErrors()) {
            var results = companies.list(user, filter, Math.max(page, 0), descending);
            int current = results.getNumber();
            model.addAttribute("page", results);
            model.addAttribute("listAddress", listAddress(filter, current, descending));
            model.addAttribute("sortAddress", listAddress(filter, 0, !descending));
            model.addAttribute("previousAddress", listAddress(filter, current - 1, descending));
            model.addAttribute("nextAddress", listAddress(filter, current + 1, descending));
        }
        if (partial) {
            return "crm/companies :: results";
        }
        model.addAttribute("leading", leading);
        model.addAttribute("dictionaries", companies.dictionaries(user));
        model.addAttribute("managers", leading ? companies.managers(user) : List.of());
        return "crm/companies";
    }

    @GetMapping("/companies/{id}")
    public String detail(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                         @RequestParam(defaultValue = "false") boolean edit,
                         @RequestParam(defaultValue = "overview") String tab,
                         @RequestParam(defaultValue = "company") String context,
                         @RequestParam(defaultValue = "0") int historyPage, Model model) {
        var merged = companies.mergedTarget(user, id);
        if (merged.isPresent()) {
            return "redirect:" + keepRegistry(path(merged.get(), ""), (String) model.getAttribute("registryReturn"));
        }
        String activeTab = switch (tab) {
            case "structure", "people", "history" -> tab;
            default -> "overview";
        };
        boolean overview = "overview".equals(activeTab);
        boolean leading = access.require(user).leading();
        model.addAttribute("leading", leading);
        if (overview) {
            var detail = companies.detail(user, id);
            model.addAttribute("detail", detail);
            model.addAttribute("company", detail.company());
            model.addAttribute("activeDeals", maps.activeDeals(user, id));
            model.addAttribute("marketing", marketing.links(user, MarketingTarget.COMPANY, id));
            model.addAttribute("drawnSites", maps.drawnOnlySites(user, id));
            model.addAttribute("otherCompanies", edit && leading ? companies.otherCompanies(user, id) : List.of());
        } else if ("history".equals(activeTab)) {
            model.addAttribute("company", companies.company(user, id));
            model.addAttribute("historyPage", companies.history(user, id, Math.max(historyPage, 0)));
        } else {
            model.addAttribute("company", companies.company(user, id));
        }

        boolean canAssign = overview && edit && access.require(user).leading();
        String from = (String) model.getAttribute("registryReturn");
        model.addAttribute("companyPath", path(id, ""));
        model.addAttribute("registrySuffix", from == null ? "" : "?from=" + encode(from));
        model.addAttribute("backToList", from == null ? COMPANIES : from);
        model.addAttribute("modeAddress", keepRegistry(cardAddress(id, !edit, activeTab, context), from));
        model.addAttribute("overviewAddress", keepRegistry(cardAddress(id, edit, "overview", "company"), from));
        model.addAttribute("structureAddress", keepRegistry(cardAddress(id, edit, "structure", "company"), from));
        model.addAttribute("peopleAddress", keepRegistry(cardAddress(id, edit, "people", "company"), from));
        model.addAttribute("historyAddress", keepRegistry(cardAddress(id, edit, "history", "company"), from));
        model.addAttribute("companyTab", activeTab);
        model.addAttribute("editing", edit);
        model.addAttribute("canAssign", canAssign);
        model.addAttribute("managers", canAssign ? companies.managers(user) : List.of());
        return "crm/detail";
    }

    private static String cardAddress(long id, boolean editing, String tab, String context) {
        String address = editing ? editingPath(id) : path(id, "");
        if (!"overview".equals(tab)) {
            address += (editing ? "&" : "?") + "tab=" + tab;
        }
        if ("people".equals(tab) && context.matches("(?:site|deal):[1-9][0-9]{0,18}")) {
            address += "&context=" + encode(context);
        }
        return address;
    }

    @GetMapping("/companies/new")
    public String newCompany(@AuthenticationPrincipal HubUserDetails user, Model model) {
        access.require(user);
        model.addAttribute("form", new CompanyForm(null, null, null, null, null, null, null, false, false));
        return companyForm(user, model, null, "crm.company.new", COMPANIES);
    }

    @PostMapping("/companies")
    public String addCompany(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute("form") CompanyForm data,
                             BindingResult result, Model model) {
        access.require(user);
        if (!result.hasErrors()) {
            try {
                return "redirect:" + keepRegistry(path(companies.addCompany(user, data), ""), (String) model.getAttribute("registryReturn"));
            } catch (CrmRuleException error) {
                ruleError(model, error);
            }
        }
        return companyForm(user, model, null, "crm.company.new", COMPANIES);
    }

    @GetMapping("/companies/{id}/edit")
    public String editCompany(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        Company company = companies.company(user, id);
        model.addAttribute("form", new CompanyForm(company.name(), company.inn(), company.category(), company.region(),
                company.industry(), company.channel(), company.version(), false, false));
        return companyForm(user, model, company, "crm.company.edit", path(id, "/edit"));
    }

    @PostMapping("/companies/{id}/edit")
    public String saveCompany(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                              @Valid @ModelAttribute("form") CompanyForm data, BindingResult result, Model model) {
        Company company = companies.company(user, id);
        if (!result.hasErrors()) {
            try {
                companies.editCompany(user, id, data);
                return "redirect:" + keepRegistry(editingPath(id), (String) model.getAttribute("registryReturn"));
            } catch (CrmRuleException error) {
                ruleError(model, error);
            }
        }
        return companyForm(user, model, company, "crm.company.edit", path(id, "/edit"));
    }

    private String companyForm(HubUserDetails user, Model model, Company company, String title, String action) {
        model.addAttribute("dictionaries", companies.dictionaries(user));
        model.addAttribute("extendDictionaries", companies.canExtendDictionaries(user));
        return form(model, company, "company", title, action);
    }

    @GetMapping("/companies/{id}/profile")
    public String editProfile(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        var p = companies.profile(user, id);
        model.addAttribute("form", new ProfileForm(p.fullName(), p.shortName(), p.kpp(), p.ogrn(), p.country(),
                p.macroregion(), p.locality(), p.activityType(), p.priceLevel(), p.workTerms(), p.version()));
        return form(model, companies.company(user, id), "profile", "crm.profile.edit", path(id, "/profile"));
    }

    @PostMapping("/companies/{id}/profile")
    public String saveProfile(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                              @Valid @ModelAttribute("form") ProfileForm data, BindingResult result, Model model) {
        Company company = companies.company(user, id);
        if (!result.hasErrors()) {
            try {
                companies.editProfile(user, id, data);
                return "redirect:" + keepRegistry(editingPath(id), (String) model.getAttribute("registryReturn"));
            } catch (CrmRuleException error) {
                ruleError(model, error);
            }
        }
        return form(model, company, "profile", "crm.profile.edit", path(id, "/profile"));
    }

    @PostMapping("/companies/{id}/flags")
    public String saveFlags(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                            @Valid @ModelAttribute FlagsForm data, BindingResult result,
                            @RequestParam(name = "from", required = false) String from, RedirectAttributes redirect) {
        if (result.hasErrors()) {
            requireLead(user, id);
            redirect.addFlashAttribute("holdingError", "crm.error.fields");
        } else {
            holdingAction(redirect, () -> companies.editFlags(user, id, data));
        }
        return "redirect:" + keepRegistry(editingPath(id), registryReturn(from));
    }

    @PostMapping("/companies/{id}/parent")
    public String setParent(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                            @RequestParam(required = false) Long parentId,
                            @RequestParam(name = "from", required = false) String from, RedirectAttributes redirect) {
        holdingAction(redirect, () -> companies.setParent(user, id, parentId));
        return "redirect:" + keepRegistry(editingPath(id), registryReturn(from));
    }

    @PostMapping("/companies/{id}/related")
    public String addRelated(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                             @RequestParam long otherId,
                             @RequestParam(name = "from", required = false) String from, RedirectAttributes redirect) {
        holdingAction(redirect, () -> companies.addRelated(user, id, otherId));
        return "redirect:" + keepRegistry(editingPath(id), registryReturn(from));
    }

    @PostMapping("/companies/{id}/related/{otherId}/remove")
    public String removeRelated(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                                @PathVariable long otherId,
                                @RequestParam(name = "from", required = false) String from, RedirectAttributes redirect) {
        holdingAction(redirect, () -> companies.removeRelated(user, id, otherId));
        return "redirect:" + keepRegistry(editingPath(id), registryReturn(from));
    }

    @PostMapping("/companies/{id}/merge")
    public String merge(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                        @RequestParam long targetId, @RequestParam long version,
                        @RequestParam(name = "from", required = false) String from, RedirectAttributes redirect) {
        try {
            companies.merge(user, id, targetId, version);
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("holdingError", error.code());
            return "redirect:" + keepRegistry(editingPath(id), registryReturn(from));
        }
        return "redirect:" + keepRegistry(path(targetId, ""), registryReturn(from));
    }

    @GetMapping("/prospects")
    public String prospects(@AuthenticationPrincipal HubUserDetails user,
                            @RequestParam(defaultValue = "") String level, Model model) {
        String safe = List.of("HOT", "WARM", "COLD").contains(level) ? level : "";
        model.addAttribute("rows", companies.prospects(user, safe));
        model.addAttribute("level", safe);
        return "crm/prospects";
    }

    private void requireLead(HubUserDetails user, long id) {
        if (!access.require(user).leading()) {
            throw new org.springframework.security.access.AccessDeniedException("CRM team lead required");
        }
        companies.company(user, id);
    }

    private static void holdingAction(RedirectAttributes redirect, Runnable action) {
        try {
            action.run();
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("holdingError", error.code());
        }
    }

    @GetMapping("/companies/{id}/legal/new")
    public String newLegal(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        model.addAttribute("form", new LegalForm(null, "RU", "ИНН", null, null));
        return form(model, companies.company(user, id), "legal", "crm.legal.new", path(id, "/legal"));
    }

    @PostMapping("/companies/{id}/legal")
    public String addLegal(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                           @Valid @ModelAttribute("form") LegalForm data, BindingResult result, Model model) {
        Company company = companies.company(user, id);
        if (!result.hasErrors()) {
            try {
                companies.addLegal(user, id, data);
                return "redirect:" + keepRegistry(editingPath(id), (String) model.getAttribute("registryReturn"));
            } catch (CrmRuleException error) {
                ruleError(model, error);
            }
        }
        return form(model, company, "legal", "crm.legal.new", path(id, "/legal"));
    }

    @GetMapping("/companies/{id}/sites/new")
    public String newSite(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        model.addAttribute("form", new SiteForm(SiteKind.BRANCH, null, null, null));
        return siteForm(user, id, model);
    }

    @PostMapping("/companies/{id}/sites")
    public String addSite(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                          @Valid @ModelAttribute("form") SiteForm data, BindingResult result, Model model) {
        if (result.hasErrors()) {
            return siteForm(user, id, model);
        }
        companies.addSite(user, id, data);
        return "redirect:" + keepRegistry(editingPath(id), (String) model.getAttribute("registryReturn"));
    }

    private String siteForm(HubUserDetails user, long id, Model model) {
        model.addAttribute("kinds", SiteKind.values());
        return form(model, companies.company(user, id), "site", "crm.site.new", path(id, "/sites"));
    }

    @GetMapping("/companies/{id}/contacts/new")
    public String newContact(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        model.addAttribute("form", new ContactForm(null, null, null, null, List.of(), null));
        return contactForm(user, id, null, model);
    }

    @GetMapping("/companies/{id}/contacts/{contactId}/edit")
    public String editContact(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                              @PathVariable long contactId, Model model) {
        model.addAttribute("form", companies.contactForm(user, id, contactId));
        return contactForm(user, id, contactId, model);
    }

    @PostMapping({"/companies/{id}/contacts", "/companies/{id}/contacts/{contactId}/edit"})
    public String saveContact(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                              @PathVariable(required = false) Long contactId, @Valid @ModelAttribute("form") ContactForm data,
                              BindingResult result, Model model) {
        if (!result.hasErrors()) {
            try {
                companies.saveContact(user, id, contactId, data);
                return "redirect:" + keepRegistry(editingPath(id), (String) model.getAttribute("registryReturn"));
            } catch (CrmRuleException error) {
                ruleError(model, error);
            }
        }
        if (contactId != null) {
            companies.contactForm(user, id, contactId);
        }
        return contactForm(user, id, contactId, model);
    }

    private String contactForm(HubUserDetails user, long id, Long contactId, Model model) {
        model.addAttribute("sites", companies.sites(user, id));
        model.addAttribute("people", companies.peopleElsewhere(user, id));
        return form(model, companies.company(user, id), "contact", contactId == null ? "crm.contact.new" : "crm.contact.edit",
                path(id, contactId == null ? "/contacts" : "/contacts/" + contactId + "/edit"));
    }

    @PostMapping("/companies/{id}/assignments")
    public String assign(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                         @Valid @ModelAttribute AssignmentForm data, BindingResult result,
                         @RequestParam(name = "from", required = false) String from, RedirectAttributes redirect) {
        if (result.hasErrors()) {
            if (!access.require(user).leading()) {
                throw new org.springframework.security.access.AccessDeniedException("CRM team lead required");
            }
            companies.company(user, id);
            redirect.addFlashAttribute("assignmentError", "crm.error.assignmentForm");
        } else {
            try {
                companies.assign(user, id, data);
            } catch (CrmRuleException error) {
                redirect.addFlashAttribute("assignmentError", error.code());
            }
        }
        return "redirect:" + keepRegistry(editingPath(id), registryReturn(from));
    }

    private static void ruleError(Model model, CrmRuleException error) {
        model.addAttribute("ruleError", error.code());
        model.addAttribute("matchingCompany", error.match());
    }

    private static String form(Model model, Company company, String kind, String title, String action) {
        model.addAttribute("company", company);
        model.addAttribute("formKind", kind);
        model.addAttribute("titleKey", title);
        String from = (String) model.getAttribute("registryReturn");
        model.addAttribute("formAction", keepRegistry(action, from));
        model.addAttribute("backPath", company == null ? (from == null ? COMPANIES : from)
                : keepRegistry(editingPath(company.id()), from));
        return "crm/form";
    }

    private static String listAddress(Filter filter, int page, boolean descending) {
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("q", filter.q());
        parameters.put("category", filter.category());
        parameters.put("region", filter.region());
        parameters.put("industry", filter.industry());
        parameters.put("channel", filter.channel());
        parameters.put("owner", filter.owner() == null ? "" : filter.owner().toString());
        parameters.put("status", filter.status());
        parameters.put("descending", descending ? "true" : "");
        parameters.put("page", page > 0 ? Integer.toString(page) : "");
        String query = parameters.entrySet().stream().filter(entry -> !entry.getValue().isEmpty())
                .map(entry -> entry.getKey() + "=" + encode(entry.getValue())).collect(Collectors.joining("&"));
        return query.isEmpty() ? COMPANIES : COMPANIES + "?" + query;
    }

    private static String keepRegistry(String address, String from) {
        if (from == null || COMPANIES.equals(from)) {
            return address;
        }
        return address + (address.contains("?") ? "&" : "?") + "from=" + encode(from);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String path(long id, String suffix) {
        return COMPANIES + "/" + id + suffix;
    }

    private static String editingPath(long id) {
        return path(id, "?edit=true");
    }
}
