package ru.eltex.producthub.crm.web;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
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
import org.springframework.web.util.UriComponentsBuilder;

import ru.eltex.producthub.crm.domain.DealData.Comment;
import ru.eltex.producthub.crm.domain.DealData.Deal;
import ru.eltex.producthub.crm.domain.DealData.DealType;
import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.domain.DealData.Feed;
import ru.eltex.producthub.crm.domain.DealData.LineShare;
import ru.eltex.producthub.crm.domain.DealData.ManagerCategory;
import ru.eltex.producthub.crm.domain.DealData.Option;
import ru.eltex.producthub.crm.domain.DealData.Outcome;
import ru.eltex.producthub.crm.domain.DealData.PartyKind;
import ru.eltex.producthub.crm.domain.DealData.Pipeline;
import ru.eltex.producthub.crm.domain.DealData.Priority;
import ru.eltex.producthub.crm.domain.DealData.Sort;
import ru.eltex.producthub.crm.domain.DealData.Stage;
import ru.eltex.producthub.crm.domain.DealData.State;
import ru.eltex.producthub.crm.domain.DealData.Work;
import ru.eltex.producthub.crm.domain.DealForms.DealForm;
import ru.eltex.producthub.crm.domain.DealForms.EventForm;
import ru.eltex.producthub.crm.domain.DealForms.Filter;
import ru.eltex.producthub.crm.domain.DealForms.PartyForm;
import ru.eltex.producthub.crm.domain.DealForms.ProposalForm;
import ru.eltex.producthub.crm.domain.DealForms.TaskForm;
import ru.eltex.producthub.crm.repo.DealExtrasRepository;
import ru.eltex.producthub.crm.repo.DealExtrasRepository.MarketingTarget;
import ru.eltex.producthub.crm.repo.LossRepository.Kind;
import ru.eltex.producthub.crm.service.CrmAccess;
import ru.eltex.producthub.crm.service.CrmRuleException;
import ru.eltex.producthub.crm.service.DealCommentService;
import ru.eltex.producthub.crm.service.DealDictionaryService;
import ru.eltex.producthub.crm.service.DealService;
import ru.eltex.producthub.crm.service.DealSpecificationService;
import ru.eltex.producthub.crm.service.LossService;
import ru.eltex.producthub.crm.service.MarketingEventService;
import ru.eltex.producthub.crm.service.PortalStatusService;
import ru.eltex.producthub.crm.service.SavedViewService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.web.Toasts;

@Controller
@RequestMapping("/crm/deals")
public class DealController {

    private static final String BASE = "/crm/deals";
    private static final List<String> FILTERS = List.of("q", "company", "site", "owner", "state", "direction", "partner",
            "from", "through", "registrationThrough", "registrationExpired", "noNext", "resumeDue", "article", "priority", "priceType",
            "marketing", "deep", "sort", "mine");
    static final Locale RU = Locale.forLanguageTag("ru");
    private final DealService service;
    private final CrmAccess access;
    private final MessageSource messages;
    private final LossService losses;
    private final DealDictionaryService dictionary;
    private final MarketingEventService marketing;
    private final DealSpecificationService specification;
    private final DealCommentService comments;
    private final PortalStatusService portalStatuses;
    private final SavedViewService views;

    public DealController(DealService service, CrmAccess access, MessageSource messages, LossService losses,
                          DealDictionaryService dictionary, MarketingEventService marketing, DealSpecificationService specification,
                          DealCommentService comments, PortalStatusService portalStatuses, SavedViewService views) {
        this.dictionary = dictionary;
        this.marketing = marketing;
        this.specification = specification;
        this.comments = comments;
        this.portalStatuses = portalStatuses;
        this.views = views;
        this.losses = losses;
        this.service = service;
        this.access = access;
        this.messages = messages;
    }

    @ModelAttribute("activeMenu")
    public String menu() {
        return "crm";
    }

    @ModelAttribute("dealBack")
    public String back(@RequestParam(required = false) String back) {
        return DealRegistryUi.backAddress(back);
    }

    @GetMapping
    public String registry(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute("filter") Filter filter,
                           BindingResult errors, @RequestParam(defaultValue = "false") boolean board,
                           @RequestParam(defaultValue = "0") int page, HttpServletRequest request, Locale locale, Model model) {
        var scope = access.require(user);
        Filter scoped = service.withScope(user, filter);
        List<Pipeline> pipelines = service.pipelines(user);
        Long pipeline = filter.pipeline();
        if (pipeline == null && !pipelines.isEmpty()) {
            pipeline = pipelines.getFirst().id();
        }
        Long selected = pipeline;
        boolean knownPipeline = selected != null && pipelines.stream().anyMatch(p -> p.id() == selected);
        model.addAttribute("selectedPipeline", knownPipeline ? selected : null);
        model.addAttribute("pipelines", pipelines);
        var stages = knownPipeline ? service.stages(user, selected) : List.<Stage>of();
        var companies = service.companies(user);
        var locations = service.locations(user);
        var managers = service.managers(user);
        model.addAttribute("stages", stages);
        model.addAttribute("companies", companies);
        model.addAttribute("locations", locations);
        model.addAttribute("managers", managers);
        model.addAttribute("registryAddress", DealRegistryUi.registryAddress(request, ""));
        model.addAttribute("pipelineName", pipelines.stream().filter(p -> selected != null && p.id() == selected)
                .map(Pipeline::name).findFirst().orElse(""));
        model.addAttribute("filterError", errors.hasErrors());
        Map<String, String> values = new LinkedHashMap<>();
        pipelines.stream().filter(p -> filter.pipeline() != null && p.id() == filter.pipeline()).findFirst()
                .ifPresent(p -> values.put("pipeline", p.name()));
        stages.stream().filter(s -> filter.stage() != null && s.id() == filter.stage()).findFirst()
                .ifPresent(s -> values.put("stage", s.name()));
        optionLabel(values, "company", companies, filter.company());
        optionLabel(values, "site", locations, filter.site());
        optionLabel(values, "owner", managers, filter.owner());
        var priceTypes = dictionary.all(user, DealExtrasRepository.Kind.PRICE_TYPE).stream().map(i -> new Option(i.id(), i.name())).toList();
        var events = marketing.options(user);
        optionLabel(values, "priceType", priceTypes, filter.priceType());
        optionLabel(values, "marketing", events, filter.marketing());
        if (filter.priority() != null) {
            values.put("priority", messages.getMessage("crm.deal.priority." + filter.priority(), null, locale));
        }
        model.addAttribute("priceTypes", priceTypes);
        model.addAttribute("marketingEvents", events);
        model.addAttribute("priorities", Priority.values());
        model.addAttribute("views", views.views(user));
        model.addAttribute("counters", service.counters(user, scoped));
        model.addAttribute("columnOptions", DealRegistryUi.Column.values());
        var shown = DealRegistryUi.columns(request);
        model.addAttribute("shown", shown.stream().map(Enum::name).toList());
        model.addAttribute("customColumns", !shown.equals(DealRegistryUi.DEFAULT_COLUMNS));
        String address = DealRegistryUi.registryAddress(request, "page");
        model.addAttribute("exportAddress", BASE + "/export" + address.substring(BASE.length()));
        if (filter.state() != null) {
            values.put("state", messages.getMessage("crm.deal.state." + filter.state(), null, locale));
        }
        var labels = Map.ofEntries(Map.entry("pipeline", "crm.pipeline"), Map.entry("stage", "crm.deal.stage"),
                Map.entry("state", "crm.deal.state"), Map.entry("owner", "crm.owner"), Map.entry("direction", "crm.direction"),
                Map.entry("company", "crm.deal.company"), Map.entry("site", "crm.deal.site"), Map.entry("partner", "crm.deal.partner"),
                Map.entry("from", "crm.deal.from"), Map.entry("through", "crm.deal.through"),
                Map.entry("registrationThrough", "crm.deal.registrationThrough"), Map.entry("registrationExpired", "crm.deal.registrationExpired"),
                Map.entry("noNext", "crm.deal.noNext"), Map.entry("resumeDue", "crm.deal.resumeDue"),
                Map.entry("article", "crm.item.article"), Map.entry("priority", "crm.deal.priority"),
                Map.entry("priceType", "crm.deal.priceType"), Map.entry("marketing", "crm.marketing"));
        Map<String, String> localized = new LinkedHashMap<>();
        labels.forEach((key, message) -> localized.put(key, messages.getMessage(message, null, locale)));
        model.addAttribute("chips", DealRegistryUi.chips(request, localized, values));
        model.addAttribute("leading", scope.leading());
        model.addAttribute("mine", Boolean.TRUE.equals(scoped.mine()));
        model.addAttribute("board", board);
        model.addAttribute("states", State.values());
        model.addAttribute("sorts", Sort.values());
        model.addAttribute("today", service.today());
        if (!errors.hasErrors() && knownPipeline) {
            if (board) {
                var columns = service.board(user, scoped, selected);
                model.addAttribute("columns", columns);
                model.addAttribute("boardEmpty", columns.stream().noneMatch(column -> column.count() > 0));
                Map<Long, String> stageLinks = new LinkedHashMap<>();
                for (var c : columns) {
                    var url = UriComponentsBuilder.fromPath(BASE).queryParam("pipeline", selected).queryParam("stage", c.stage().id());
                    for (String parameter : FILTERS) {
                        String value = request.getParameter(parameter);
                        if (value != null && !value.isBlank()) {
                            url.queryParam(parameter, value);
                        }
                    }
                    stageLinks.put(c.stage().id(), url.build().encode().toUriString());
                }
                model.addAttribute("stageLinks", stageLinks);
            } else {
                model.addAttribute("page", service.list(user, scoped, Math.max(0, page)));
            }
        }
        return "crm/deals/index";
    }

    private static void optionLabel(Map<String, String> values, String key, List<Option> options, Long id) {
        if (id != null) {
            options.stream().filter(option -> option.id() == id).findFirst()
                    .ifPresent(option -> values.put(key, option.name()));
        }
    }

    @PostMapping("/{id}/flag")
    public String flag(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                       @RequestParam String flag, @RequestParam(required = false) String back) {
        service.setFlag(user, id, flag);
        return redirect(id, back);
    }

    @GetMapping("/{id}")
    public String card(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                       @RequestParam(required = false) EventKind event, @RequestParam(required = false) Feed feed,
                       Model model) {
        // Вид события уточняет только историю изменений; выбор другой ленты его отменяет
        Feed shown = feed != null ? feed : event != null ? Feed.CHANGES : Feed.ALL;
        EventKind kind = shown == Feed.CHANGES ? event : null;
        var card = service.card(user, id, kind, shown);
        var scope = access.require(user);
        boolean canManage = scope.leading() || card.deal().ownerId() == user.getId();
        model.addAttribute("card", card);
        model.addAttribute("transitionBlocks", service.transitionBlocks(card));
        model.addAttribute("canOpenCompany", service.canOpenCompany(user, card.deal().companyId()));
        model.addAttribute("canManage", canManage);
        model.addAttribute("payment", service.payment(id));
        model.addAttribute("managers", canManage ? service.managers(user) : List.of());
        model.addAttribute("assignees", service.taskAssignees(user, card));
        model.addAttribute("lead", scope.leading());
        model.addAttribute("viewer", user.getId());
        model.addAttribute("today", service.today());
        model.addAttribute("partyKinds", PartyKind.values());
        model.addAttribute("outcomes", Outcome.values());
        model.addAttribute("lossReasons", losses.options(user, Kind.REASON));
        model.addAttribute("competitors", losses.options(user, Kind.COMPETITOR));
        model.addAttribute("manualEvents", DealService.MANUAL_EVENTS);
        model.addAttribute("eventKinds", Arrays.stream(EventKind.values()).filter(k -> k != EventKind.COMMENT).toList());
        model.addAttribute("eventFilter", kind);
        model.addAttribute("feed", shown.name());
        model.addAttribute("comments", comments.comments(user, id).stream().collect(Collectors.toMap(Comment::eventId, c -> c)));
        model.addAttribute("items", specification.items(user, id));
        model.addAttribute("marketing", marketing.links(user, MarketingTarget.DEAL, id));
        model.addAttribute("portalStatus", portalStatuses.resolve(user, card.deal().legacyStatus()).orElse(null));
        var contacts = service.contactOptions(user, card.deal());
        model.addAttribute("contacts", contacts);
        model.addAttribute("partnerContacts", contacts.stream()
                .filter(c -> Objects.equals(c.companyId(), card.deal().partnerCompanyId())).toList());
        model.addAttribute("canOpenPartner", card.deal().partnerCompanyId() != null
                && service.canOpenCompany(user, card.deal().partnerCompanyId()));
        if (canManage) {
            model.addAttribute("roles", dictionary.all(user, DealExtrasRepository.Kind.TEAM_ROLE));
            model.addAttribute("priceTypes", dictionary.all(user, DealExtrasRepository.Kind.PRICE_TYPE));
            model.addAttribute("priorities", Priority.values());
            model.addAttribute("companies", service.companies(user));
        }
        return "crm/deals/card";
    }

    @GetMapping("/new")
    public String newDeal(@AuthenticationPrincipal HubUserDetails user, @RequestParam(required = false) Long company,
                          @RequestParam(required = false) Long pipeline, Model model) {
        var scope = access.require(user);
        var available = service.pipelines(user);
        Long chosen = pipeline == null && !available.isEmpty() ? Long.valueOf(available.getFirst().id()) : pipeline;
        model.addAttribute("form", new DealForm(null, company, null, chosen, scope.leading() ? null : user.getId(),
                null, null, null, null, null, null, null, null, null, null, null, DealType.PROJECT, ManagerCategory.PIPELINE, null, List.of(), Map.of()));
        return editPage(user, null, model);
    }

    @PostMapping
    public String create(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute("form") DealForm form,
                         BindingResult validation, Model model) {
        keepRejectedForm(form, validation, model);
        if (!validation.hasErrors()) {
            try {
                return redirect(service.create(user, form), (String) model.getAttribute("dealBack"));
            } catch (CrmRuleException error) {
                model.addAttribute("error", error.code());
            }
        }
        return editPage(user, null, model);
    }

    @GetMapping("/{id}/edit")
    public String edit(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, Model model) {
        Deal d = service.deal(user, id);
        model.addAttribute("form", new DealForm(d.name(), d.companyId(), d.siteId(), d.pipelineId(), d.ownerId(),
                d.direction(), d.description(), d.productClass(), d.specificationUrl(), d.expectedDateSource(),
                d.registrationRef(), d.registrationStatus(), d.registrationUntil(), d.amount(), d.currency(), d.version(),
                d.dealType(), d.managerCategory(), d.expectedPaymentOn(), service.lineShares(user, id).stream().map(LineShare::lineId).toList(),
                service.lineShares(user, id).stream().collect(java.util.stream.Collectors.toMap(LineShare::lineId, LineShare::share))));
        return editPage(user, d, model);
    }

    @PostMapping("/{id}/edit")
    public String save(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                       @Valid @ModelAttribute("form") DealForm form, BindingResult validation, Model model) {
        Deal d = service.deal(user, id);
        keepRejectedForm(form, validation, model);
        if (!validation.hasErrors()) {
            try {
                service.edit(user, id, form);
                return redirect(id, (String) model.getAttribute("dealBack"));
            } catch (CrmRuleException error) {
                model.addAttribute("error", error.code());
            }
        }
        return editPage(user, d, model);
    }

    /**
     * Если значение не удалось даже преобразовать (текст в сумме, неверная дата), Spring не кладет форму в модель,
     * и страница с ошибками падала с 500. Подставляем пустую форму с теми же ошибками и введенными значениями.
     */
    private static void keepRejectedForm(DealForm form, BindingResult validation, Model model) {
        if (validation.getTarget() != null) {
            return;
        }
        DealForm blank = form != null ? form
                : new DealForm(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, DealType.PROJECT, ManagerCategory.PIPELINE, null, List.of(), Map.of());
        org.springframework.validation.BeanPropertyBindingResult fresh =
                new org.springframework.validation.BeanPropertyBindingResult(blank, "form");
        for (org.springframework.validation.FieldError e : validation.getFieldErrors()) {
            fresh.addError(new org.springframework.validation.FieldError("form", e.getField(), e.getRejectedValue(), true,
                    e.getCodes(), e.getArguments(), e.getDefaultMessage()));
        }
        validation.getGlobalErrors().forEach(fresh::addError);
        model.addAttribute("form", blank);
        model.addAttribute(BindingResult.MODEL_KEY_PREFIX + "form", fresh);
    }

    private String editPage(HubUserDetails user, Deal deal, Model model) {
        boolean lead = access.require(user).leading();
        if (deal != null && !lead && deal.ownerId() != user.getId()) {
            throw new AccessDeniedException("CRM deal owner required");
        }
        var companies = new ArrayList<>(service.companies(user));
        var sites = new ArrayList<>(service.siteOptions(user));
        if (deal != null && companies.stream().noneMatch(c -> c.id() == deal.companyId())) {
            companies.add(new Option(deal.companyId(), deal.companyName()));
            sites.addAll(service.locationsForDeal(user, deal.id()));
        }
        var quarters = new ArrayList<String>();
        for (int year = 2027; year <= 2032; year++) {
            for (int quarter = 1; quarter <= 4; quarter++) {
                quarters.add(quarter + "Q " + String.format("%02d", year % 100) + "'");
            }
        }
        model.addAttribute("quarters", quarters);
        model.addAttribute("dealTypes", DealType.values());
        model.addAttribute("categories", ManagerCategory.values());
        model.addAttribute("lineOptions", service.lineOptions(user));
        model.addAttribute("existing", deal);
        model.addAttribute("sites", sites);
        model.addAttribute("companies", companies);
        model.addAttribute("pipelines", service.pipelines(user));
        model.addAttribute("managers", lead ? service.managers(user) : List.of(new Option(user.getId(), user.getFullName())));
        return "crm/deals/form";
    }

    @GetMapping("/work")
    public String work(@AuthenticationPrincipal HubUserDetails user, @RequestParam(defaultValue = "ALL") Work view,
                       @RequestParam(defaultValue = "false") boolean mine, Model model) {
        model.addAttribute("mode", view);
        model.addAttribute("leading", access.require(user).leading());
        model.addAttribute("today", service.today());
        model.addAttribute("modes", Work.values());
        model.addAttribute("mine", mine);
        model.addAttribute("tasks", service.work(user, view, mine));
        model.addAttribute("taskDeals", service.taskDeals(user));
        model.addAttribute("taskAssignees", service.taskMembers(user));
        model.addAttribute("taskCounts", service.work(user, view, mine).stream()
                .collect(java.util.stream.Collectors.groupingBy(ru.eltex.producthub.crm.domain.DealData.Task::status, java.util.stream.Collectors.counting())));
        model.addAttribute("viewer", user.getId());
        return "crm/deals/work";
    }

    @GetMapping("/work/archive")
    public String taskArchive(@AuthenticationPrincipal HubUserDetails user,
                              @RequestParam(defaultValue = "") String q, Model model) {
        String query = q.strip();
        var groups = new java.util.LinkedHashMap<String, java.util.List<ru.eltex.producthub.crm.domain.DealData.Task>>();
        for (var task : service.archivedTasks(user)) {
            String text = (task.title() + " " + task.dealName() + " " + task.assigneeName()).toLowerCase(java.util.Locale.ROOT);
            if (!text.contains(query.toLowerCase(java.util.Locale.ROOT))) continue;
            String day = task.doneAt() == null ? "Без даты закрытия" : task.doneAt().toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"));
            groups.computeIfAbsent(day, ignored -> new java.util.ArrayList<>()).add(task);
        }
        model.addAttribute("archiveGroups", groups);
        model.addAttribute("query", query);
        return "crm/deals/task-archive";
    }

    @PostMapping("/work/tasks")
    public String workTask(@AuthenticationPrincipal HubUserDetails user, @RequestParam long dealId,
                           @Valid @ModelAttribute TaskForm form, BindingResult validation, RedirectAttributes redirect) {
        if (validation.hasErrors()) {
            redirect.addFlashAttribute("error", "crm.error.fields");
        } else {
            try { service.addTask(user, dealId, form); }
            catch (CrmRuleException error) { redirect.addFlashAttribute("error", error.code()); }
        }
        return "redirect:/crm/deals/work";
    }

    @PostMapping("/{id}/tasks/{task}/archive")
    public String archiveTask(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long task,
                              @RequestParam(defaultValue = "ALL") Work view,
                              @RequestParam(defaultValue = "false") boolean mine) {
        service.archiveTask(user, id, task);
        return "redirect:/crm/deals/work?view=" + view.name() + (mine ? "&mine=true" : "");
    }

    @PostMapping("/{id}/tasks/{task}/status")
    public String taskStatus(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long task,
                             @RequestParam String status, @RequestParam(defaultValue = "ALL") Work view,
                             @RequestParam(defaultValue = "false") boolean mine, RedirectAttributes redirect) {
        try {
            service.changeTaskStatus(user, id, task, status);
            if ("DONE".equals(status)) Toasts.success(redirect, "crm.task.completedToast");
        } catch (CrmRuleException error) { redirect.addFlashAttribute("error", error.code()); }
        return "redirect:/crm/deals/work?view=" + view.name() + (mine ? "&mine=true" : "");
    }

    @PostMapping("/{id}/stage")
    public String stage(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam long stage,
                        @RequestParam long version, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        try {
            service.transition(user, id, stage, version);
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("stageError", error.code());
            redirect.addFlashAttribute("error", error.code());
        }
        return redirect(id, back);
    }

    @PostMapping("/{id}/stage/board")
    public ResponseEntity<String> boardMove(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                                            @RequestParam long stage, @RequestParam long version, Locale locale) {
        try {
            service.transition(user, id, stage, version);
            return ResponseEntity.noContent().build();
        } catch (CrmRuleException error) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(messages.getMessage(error.code(), null, locale));
        }
    }

    @PostMapping("/{id}/pause")
    public String pause(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam long version,
                        @RequestParam @Size(max = 600) String reason, @RequestParam LocalDate resumeOn, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return action(id, back, redirect, () -> service.pause(user, id, version, reason, resumeOn));
    }

    @PostMapping("/{id}/resume")
    public String resume(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam long version,
                         @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return action(id, back, redirect, () -> service.resume(user, id, version));
    }

    @PostMapping("/{id}/close")
    public String close(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam long version,
                         @RequestParam Outcome outcome, @RequestParam(defaultValue = "") @Size(max = 600) String reason,
                         @RequestParam(required = false) Long lossReason, @RequestParam(required = false) Long competitor,
                         @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return action(id, back, redirect, () -> service.close(user, id, version, outcome, reason, lossReason, competitor));
    }

    @PostMapping("/{id}/payment")
    public String payment(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                          @RequestParam(required = false) java.math.BigDecimal equipmentAmount,
                          @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate paidOn,
                          @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return action(id, back, redirect, () -> service.setPayment(user, id, equipmentAmount, paidOn));
    }

    @PostMapping("/{id}/team")
    public String addTeam(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam long member,
                          @RequestParam(required = false) Long role, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return action(id, back, redirect, () -> service.addTeam(user, id, member, role));
    }

    @PostMapping("/{id}/parties")
    public String party(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                        @Valid @ModelAttribute PartyForm f, BindingResult validation, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return validated(user, id, validation, back, redirect, () -> service.addParty(user, id, f));
    }

    @PostMapping("/{id}/tasks")
    public String task(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                       @Valid @ModelAttribute TaskForm f, BindingResult validation, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return validated(user, id, validation, back, redirect, () -> service.addTask(user, id, f));
    }

    @PostMapping("/{id}/tasks/{task}/next")
    public String next(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long task,
                       @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return action(id, back, redirect, () -> service.markNext(user, id, task));
    }

    @PostMapping("/{id}/tasks/{task}/complete")
    public String complete(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long task,
                           @RequestParam(required = false) String back, RedirectAttributes redirect) {
        try {
            service.complete(user, id, task);
            Toasts.success(redirect, "crm.task.completedToast");
        } catch (CrmRuleException error) { redirect.addFlashAttribute("error", error.code()); }
        return redirect(id, back);
    }

    @PostMapping("/{id}/proposals")
    public String proposal(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                           @Valid @ModelAttribute ProposalForm f, BindingResult validation, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return validated(user, id, validation, back, redirect, () -> service.addProposal(user, id, f));
    }

    @PostMapping("/{id}/proposals/{proposal}/confirm")
    public String confirm(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long proposal,
                          @RequestParam LocalDate confirmedOn, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return action(id, back, redirect, () -> service.confirm(user, id, proposal, confirmedOn));
    }

    @PostMapping("/{id}/events")
    public String event(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                        @Valid @ModelAttribute EventForm f, BindingResult validation, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return validated(user, id, validation, back, redirect, () -> service.addEvent(user, id, f));
    }

    private String validated(HubUserDetails user, long id, BindingResult validation,
                             String back, RedirectAttributes redirect, Runnable operation) {
        if (validation.hasErrors()) {
            service.deal(user, id);
            redirect.addFlashAttribute("error", "crm.error.fields");
            return redirect(id, back);
        }
        return action(id, back, redirect, operation);
    }

    static String action(long id, String back, RedirectAttributes redirect, Runnable operation) {
        try {
            operation.run();
        } catch (CrmRuleException error) {
            redirect.addFlashAttribute("error", error.code());
        }
        return redirect(id, back);
    }

    static String redirect(long id, String back) {
        String safe = DealRegistryUi.backAddress(back);
        return "redirect:" + BASE + "/" + id + (safe == null ? "" : "?back=" + DealRegistryUi.encode(safe));
    }
}
