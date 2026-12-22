package ru.eltex.producthub.crm.service;

import static ru.eltex.producthub.crm.domain.DealForms.clean;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.common.IndexedEntityChanged;
import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.DealData.Card;
import ru.eltex.producthub.crm.domain.DealData.Column;
import ru.eltex.producthub.crm.domain.DealData.ContactOption;
import ru.eltex.producthub.crm.domain.DealData.Counters;
import ru.eltex.producthub.crm.domain.DealData.Deal;
import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.domain.DealData.Feed;
import ru.eltex.producthub.crm.domain.DealData.LineDeal;
import ru.eltex.producthub.crm.domain.DealData.LineShare;
import ru.eltex.producthub.crm.domain.DealData.LineTotal;
import ru.eltex.producthub.crm.domain.DealData.ManagerCategory;
import ru.eltex.producthub.crm.domain.DealData.Member;
import ru.eltex.producthub.crm.domain.DealData.Option;
import ru.eltex.producthub.crm.domain.DealData.Outcome;
import ru.eltex.producthub.crm.domain.DealData.Pipeline;
import ru.eltex.producthub.crm.domain.DealData.Priority;
import ru.eltex.producthub.crm.domain.DealData.Proposal;
import ru.eltex.producthub.crm.domain.DealData.RequiredField;
import ru.eltex.producthub.crm.domain.DealData.Rule;
import ru.eltex.producthub.crm.domain.DealData.RuleAssignee;
import ru.eltex.producthub.crm.domain.DealData.SiteOption;
import ru.eltex.producthub.crm.domain.DealData.Stage;
import ru.eltex.producthub.crm.domain.DealData.State;
import ru.eltex.producthub.crm.domain.DealData.Task;
import ru.eltex.producthub.crm.domain.DealData.Work;
import ru.eltex.producthub.crm.domain.DealForms.DealForm;
import ru.eltex.producthub.crm.domain.DealForms.EventForm;
import ru.eltex.producthub.crm.domain.DealForms.Filter;
import ru.eltex.producthub.crm.domain.DealForms.PartyForm;
import ru.eltex.producthub.crm.domain.DealForms.ProposalForm;
import ru.eltex.producthub.crm.domain.DealForms.TaskForm;
import ru.eltex.producthub.crm.domain.DealForms.TermsForm;
import ru.eltex.producthub.crm.event.DealChanged;
import ru.eltex.producthub.crm.event.DealTaskAssigned;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.crm.repo.DealExtrasRepository.Kind;
import ru.eltex.producthub.crm.repo.DealRepository;
import ru.eltex.producthub.crm.repo.PipelineRepository;
import ru.eltex.producthub.crm.repo.SalesPlanRepository;
import ru.eltex.producthub.search.service.SearchService;
import ru.eltex.producthub.security.HubUserDetails;

@Service
@Transactional(readOnly = true)
public class DealService {

    public static final List<EventKind> MANUAL_EVENTS = List.of(EventKind.NOTE, EventKind.CALL, EventKind.MEETING,
            EventKind.PILOT, EventKind.TENDER);
    public record TransitionPreview(String taskTitle, LocalDate deadline) {
    }

    private final SalesPlanRepository payments;
    private final CrmAccess access;
    private final CrmRepository companies;
    private final DealRepository deals;
    private final PipelineRepository pipelines;
    private final ZoneId zone;
    private final ApplicationEventPublisher publisher;
    private final LossService loss;
    private final DealDictionaryService dictionary;
    private final CrmDealSearch search;

    public DealService(CrmAccess access, CrmRepository companies, DealRepository deals, PipelineRepository pipelines,
                       @Value("${producthub.crm.zone:Asia/Novosibirsk}") String zone, ApplicationEventPublisher publisher,
                       SalesPlanRepository payments, LossService loss, DealDictionaryService dictionary,
                       CrmDealSearch search) {
        this.dictionary = dictionary;
        this.search = search;
        this.payments = payments;
        this.publisher = publisher;
        this.loss = loss;
        this.access = access;
        this.companies = companies;
        this.deals = deals;
        this.pipelines = pipelines;
        this.zone = ZoneId.of(zone);
    }

    public LocalDate today() {
        return LocalDate.now(zone);
    }

    /**
     * Выбор "Все сделки / Мои" для руководителя: явный выбор запоминается, без выбора берется сохраненный (по умолчанию - все).
     * Менеджер всегда видит только свои сделки, права не меняются.
     */
    @Transactional
    public Filter withScope(HubUserDetails user, Filter filter) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            return filter.withMine(true);
        }
        boolean mine;
        if (filter.mine() != null) {
            mine = filter.mine();
            if (mine != deals.scopePreference(scope.userId())) {
                deals.saveScopePreference(scope.userId(), mine);
            }
        } else {
            mine = deals.scopePreference(scope.userId());
        }
        return filter.withMine(mine);
    }

    public Page<Deal> list(HubUserDetails user, Filter filter, int page) {
        Scope scope = access.require(user);
        return deals.list(scope, filter, today(), PageRequest.of(page, 25), deepMatches(scope, filter));
    }

    /** Выборка для выгрузки в файл: первые limit сделок фильтра и их общее число. */
    public Page<Deal> export(HubUserDetails user, Filter filter, int limit) {
        Scope scope = access.require(user);
        return deals.list(scope, filter, today(), PageRequest.of(0, limit), deepMatches(scope, filter));
    }

    public Counters counters(HubUserDetails user, Filter filter) {
        return deals.counters(access.require(user), Boolean.TRUE.equals(filter.mine()), today());
    }

    private List<Long> deepMatches(Scope scope, Filter filter) {
        return Boolean.TRUE.equals(filter.deep()) ? search.ids(scope, clean(filter.q())) : List.of();
    }

    public List<Column> board(HubUserDetails user, Filter filter, long pipeline) {
        Scope scope = access.require(user);
        pipeline(scope, pipeline, false);
        return deals.board(scope, filter, today(), pipeline, pipelines.knownStages(pipeline), 20, deepMatches(scope, filter));
    }

    public List<Pipeline> pipelines(HubUserDetails user) {
        return pipelines.pipelines(access.require(user).team(), false);
    }

    public List<Stage> stages(HubUserDetails user, long pipelineId) {
        pipeline(access.require(user), pipelineId, false);
        return pipelines.knownStages(pipelineId);
    }

    public Card card(HubUserDetails user, long id, EventKind filter, Feed feed) {
        Deal d = deal(user, id);
        return new Card(d, pipelines.stages(d.pipelineId(), false), deals.members(id), deals.parties(id),
                deals.proposals(id), deals.tasks(id), deals.events(id, filter, feed), deals.lines(id));
    }

    public List<LineShare> lineShares(HubUserDetails user, long id) {
        deal(user, id);
        return deals.lines(id);
    }

    public List<Option> lineOptions(HubUserDetails user) {
        access.require(user);
        return deals.lineOptions();
    }

    public record LineView(Option line, List<LineDeal> deals, List<LineTotal> totals) {
    }

    /** Страница линейки: сделки, видимые пользователю, и суммы по валютам с учетом долей. */
    public LineView lineView(HubUserDetails user, long line) {
        Scope scope = access.require(user);
        Option option = deals.line(line).orElseThrow(DealService::notFound);
        List<LineDeal> rows = deals.lineDeals(scope, line);
        Map<String, LineTotal> totals = new LinkedHashMap<>();
        for (LineDeal d : rows) {
            if (d.lineAmount() != null && d.state().equals(State.ACTIVE.name())) {
                totals.merge(d.currency(), new LineTotal(d.currency(), 1, d.lineAmount()),
                        (a, b) -> new LineTotal(a.currency(), a.dealCount() + 1, a.amount().add(b.amount())));
            }
        }
        return new LineView(option, rows, List.copyOf(totals.values()));
    }

    public Deal deal(HubUserDetails user, long id) {
        return visible(access.require(user), id);
    }

    public boolean canOpenCompany(HubUserDetails user, long company) {
        return companies.company(access.require(user), company).isPresent();
    }

    public List<Option> companies(HubUserDetails user) {
        return deals.companies(access.require(user));
    }

    public List<Option> locations(HubUserDetails user) {
        return deals.locations(access.require(user));
    }

    public List<SiteOption> siteOptions(HubUserDetails user) {
        return deals.siteOptions(access.require(user));
    }

    public List<SiteOption> locationsForDeal(HubUserDetails user, long id) {
        Deal d = deal(user, id);
        return companies.sites(d.companyId()).stream().map(s -> new SiteOption(s.id(), d.companyId(), s.name())).toList();
    }

    public List<Option> managers(HubUserDetails user) {
        return companies.managers(access.require(user).team()).stream().map(m -> new Option(m.id(), m.fullName())).toList();
    }

    public List<Task> work(HubUserDetails user, Work mode, boolean mine) {
        Scope scope = access.require(user);
        Scope selected = mine && scope.leading() ? new Scope(scope.userId(), scope.team(), false) : scope;
        return deals.work(selected, mode, today());
    }

    public List<Task> archivedTasks(HubUserDetails user) {
        return deals.archivedTasks(access.require(user));
    }

    public List<Option> taskMembers(HubUserDetails user) {
        return deals.taskMembers(access.require(user));
    }

    public List<Option> taskDeals(HubUserDetails user) {
        return deals.taskDeals(access.require(user));
    }

    @Transactional
    public void archiveTask(HubUserDetails user, long id, long taskId) {
        Scope scope = access.require(user);
        Deal deal = lock(scope, id);
        Task task = task(id, taskId);
        if (!scope.leading() && task.assigneeId() != user.getId() && deal.ownerId() != user.getId()) {
            throw new AccessDeniedException("Only a deal or task owner can archive the task");
        }
        deals.archiveTask(id, taskId);
        if (Objects.equals(deal.nextTaskId(), taskId)) deals.next(id, null);
        event(user, id, EventKind.TASK, null, "В архив", task.title(), "");
    }

    @Transactional
    public void changeTaskStatus(HubUserDetails user, long id, long taskId, String status) {
        if (!List.of("NEW", "IN_PROGRESS", "REVIEW", "DONE").contains(status)) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid task status");
        }
        if ("DONE".equals(status)) {
            complete(user, id, taskId);
            return;
        }
        Scope scope = access.require(user);
        Deal deal = lock(scope, id);
        ensureActive(deal);
        Task task = task(id, taskId);
        if (!scope.leading() && task.assigneeId() != user.getId() && deal.ownerId() != user.getId()) {
            throw new AccessDeniedException("Only a deal or task owner can change the task");
        }
        if (!status.equals(task.status())) {
            deals.taskStatus(id, taskId, status);
            event(user, id, EventKind.TASK, null, task.title(), task.status(), status);
        }
    }

    public List<Option> taskAssignees(HubUserDetails user, Card card) {
        var candidates = new ArrayList<Option>();
        candidates.add(new Option(card.deal().ownerId(), card.deal().ownerName()));
        card.team().stream().filter(m -> m.id() != card.deal().ownerId()).forEach(candidates::add);
        deals.taskMembers(access.require(user)).stream()
                .filter(m -> companies.scope(m.id()).map(Scope::leading).orElse(false))
                .forEach(candidates::add);
        candidates.add(new Option(user.getId(), user.getFullName()));
        return candidates.stream().distinct().toList();
    }

    @Transactional
    public long create(HubUserDetails user, DealForm form) {
        Scope scope = access.require(user);
        pipeline(scope, form.pipelineId(), true);
        checkForm(scope, form, null);
        long stage = pipelines.stages(form.pipelineId(), false).stream().findFirst()
                .orElseThrow(() -> new CrmRuleException("crm.pipeline.error.empty")).id();
        long id = deals.add(form, stage);
        event(user, id, EventKind.CREATED, null, form.name(), "", "");
        if (!form.chosenLines().isEmpty()) {
            deals.replaceLines(id, shares(form));
            event(user, id, EventKind.UPDATED, null, "Линейки", "", linesText(deals.lines(id)));
        }
        return id;
    }

    @Transactional
    public void edit(HubUserDetails user, long id, DealForm form) {
        Scope scope = access.require(user);
        Deal d = lock(scope, id);
        managerOf(scope, d);
        checkVersion(d, form.version());
        if (form.pipelineId() != d.pipelineId()) {
            throw new CrmRuleException("crm.deal.error.pipeline");
        }
        checkForm(scope, form, d);
        deals.edit(id, form);
        Deal updated = visible(scope, id);
        event(user, id, EventKind.UPDATED, null, "", d.name(), updated.name());
        diff(user, id, EventKind.OWNER, d.ownerName(), updated.ownerName());
        diff(user, id, EventKind.LOCATION, location(d), location(updated));
        diff(user, id, EventKind.REGISTRATION, registration(d), registration(updated));
        audit(user, id, "Тип сделки", d.dealType().name(), updated.dealType().name());
        audit(user, id, "Категория менеджера", d.managerCategory().name(), updated.managerCategory().name());
        audit(user, id, "Ожидаемая дата оплаты", Objects.toString(d.expectedPaymentOn(), ""),
                Objects.toString(updated.expectedPaymentOn(), ""));
        List<LineShare> before = deals.lines(id);
        deals.replaceLines(id, shares(form));
        audit(user, id, "Линейки", linesText(before), linesText(deals.lines(id)));
    }

    @Transactional
    public void transition(HubUserDetails user, long id, long target, long version) {
        Scope scope = access.require(user);
        Deal initial = visible(scope, id);
        pipeline(scope, initial.pipelineId(), true);
        Deal d = lock(scope, id);
        ensureActive(d);
        if (d.stageId() == target) {
            return;
        }
        checkVersion(d, version);
        List<Stage> stages = pipelines.stages(d.pipelineId(), false);
        Rule rule = checkTransition(d, target, stages, pipelines.rules(d.pipelineId(), false));
        Stage from = stage(stages, d.stageId());
        Stage to = stage(stages, target);
        deals.stage(id, target);
        event(user, id, EventKind.STAGE, null, "", from.name(), to.name());
        if (rule != null && !rule.taskTitle().isBlank()) {
            long assignee = rule.taskAssignee() == RuleAssignee.AUTHOR ? user.getId() : d.ownerId();
            long task = deals.addTask(id, assignee, rule.taskTitle(), "", workingDays(today(), rule.taskDays()));
            publisher.publishEvent(new DealTaskAssigned(id, task, rule.taskTitle(), assignee, user.getId()));
            if (d.nextTaskId() == null) {
                deals.next(id, task);
            }
            event(user, id, EventKind.TASK, null, rule.taskTitle(), "", "");
        }
    }

    @Transactional
    public void pause(HubUserDetails user, long id, long version, String reason, LocalDate resume) {
        Deal d = lock(access.require(user), id);
        checkVersion(d, version);
        ensureActive(d);
        if (clean(reason).isEmpty() || resume == null) {
            throw new CrmRuleException("crm.deal.error.pause");
        }
        deals.state(id, State.PAUSED.name(), "", clean(reason), resume);
        event(user, id, EventKind.PAUSED, resume, reason, "", "");
    }

    @Transactional
    public void resume(HubUserDetails user, long id, long version) {
        Deal d = lock(access.require(user), id);
        checkVersion(d, version);
        if (d.state() != State.PAUSED) {
            throw new CrmRuleException("crm.deal.error.state");
        }
        deals.state(id, State.ACTIVE.name(), "", "", null);
        event(user, id, EventKind.RESUMED, null, "", "", "");
    }

    @Transactional
    public void close(HubUserDetails user, long id, long version, Outcome outcome, String comment, Long lossReasonId,
                      Long competitorId) {
        var scope = access.require(user);
        Deal d = lock(scope, id);
        checkVersion(d, version);
        if (d.state() == State.CLOSED) {
            throw new CrmRuleException("crm.deal.error.state");
        }
        String details = clean(comment);
        Long reason = null;
        Long competitor = null;
        if (outcome == Outcome.LOST) {
            String name = loss.checkReason(scope, lossReasonId);
            String rival = loss.checkCompetitor(scope, competitorId);
            reason = lossReasonId;
            competitor = rival.isEmpty() ? null : competitorId;
            details = String.join("; ", java.util.stream.Stream.of(name, rival.isEmpty() ? "" : "конкурент: " + rival, details)
                    .filter(v -> !v.isEmpty()).toList());
        }
        deals.state(id, State.CLOSED.name(), outcome.name(), clean(comment), null, reason, competitor);
        event(user, id, EventKind.CLOSED, null, details, d.stageName(), outcome.name());
    }

    /** Оплата: сумма оборудования и дата оплаты вручную. Дату из 1С здесь менять нельзя: при расхождении в факт идет она. */
    @Transactional
    public void setPayment(HubUserDetails user, long id, BigDecimal equipmentAmount, LocalDate paidOn) {
        Scope scope = access.require(user);
        Deal d = lock(scope, id);
        managerOf(scope, d);
        if (equipmentAmount != null && (equipmentAmount.signum() < 0 || d.amount() == null)) {
            throw new CrmRuleException("crm.deal.payment.error");
        }
        var before = payments.payment(id);
        payments.setPayment(id, equipmentAmount, paidOn);
        event(user, id, EventKind.UPDATED, paidOn, "Оплата", String.valueOf(before.paidOn()), String.valueOf(paidOn));
    }

    public SalesPlanRepository.Payment payment(long id) {
        return payments.payment(id);
    }

    @Transactional
    public void addTeam(HubUserDetails user, long id, long member, Long role) {
        Scope scope = access.require(user);
        Deal d = lock(scope, id);
        managerOf(scope, d);
        var person = companies.manager(scope.team(), member).orElseThrow(() -> new CrmRuleException("crm.error.manager"));
        String roleName = dictionary.check(scope, Kind.TEAM_ROLE, role, null);
        if (d.ownerId() != member && deals.members(id).stream().noneMatch(m -> m.id() == member)) {
            deals.addTeam(id, member, role);
            event(user, id, EventKind.TEAM, null, person.fullName(), "", roleName);
        }
    }

    @Transactional
    public void changeTeamRole(HubUserDetails user, long id, long member, Long role) {
        Scope scope = access.require(user);
        managerOf(scope, lock(scope, id));
        Member current = member(id, member);
        String roleName = dictionary.check(scope, Kind.TEAM_ROLE, role, current.roleId());
        if (!Objects.equals(current.roleId(), role)) {
            deals.teamRole(id, member, role);
            event(user, id, EventKind.TEAM, null, current.name(), current.roleName(), roleName);
        }
    }

    @Transactional
    public void removeTeam(HubUserDetails user, long id, long member) {
        Scope scope = access.require(user);
        managerOf(scope, lock(scope, id));
        Member current = member(id, member);
        deals.removeTeam(id, member);
        event(user, id, EventKind.TEAM, null, "Убран из команды: " + current.name(), "", "");
    }

    private Member member(long id, long member) {
        return deals.members(id).stream().filter(m -> m.id() == member).findFirst().orElseThrow(DealService::notFound);
    }

    /** Партнер, менеджер партнера, тип цены и приоритет. При смене партнера прежний контакт сбрасывается. */
    @Transactional
    public void setTerms(HubUserDetails user, long id, TermsForm f) {
        Scope scope = access.require(user);
        Deal d = lock(scope, id);
        managerOf(scope, d);
        checkVersion(d, f.version());
        boolean samePartner = Objects.equals(d.partnerCompanyId(), f.partnerCompanyId());
        if (f.partnerCompanyId() != null && !samePartner && companies.company(scope, f.partnerCompanyId()).isEmpty()) {
            throw new CrmRuleException("crm.deal.error.partner");
        }
        Long contact = samePartner ? f.partnerContactId() : null;
        if (contact != null && companies.contact(f.partnerCompanyId() == null ? 0 : f.partnerCompanyId(), contact).isEmpty()) {
            throw new CrmRuleException("crm.deal.error.partnerContact");
        }
        dictionary.check(scope, Kind.PRICE_TYPE, f.priceTypeId(), d.priceTypeId());
        deals.terms(id, f.priority() == null ? Priority.NORMAL : f.priority(), f.partnerCompanyId(), contact, f.priceTypeId());
        Deal updated = visible(scope, id);
        audit(user, id, "Приоритет", d.priority().name(), updated.priority().name());
        audit(user, id, "Партнер", d.partnerCompanyName(), updated.partnerCompanyName());
        audit(user, id, "Менеджер партнера", d.partnerContactName(), updated.partnerContactName());
        audit(user, id, "Тип цены", d.priceTypeName(), updated.priceTypeName());
    }

    /** Контакты для внешней команды: заказчик и партнер, если пользователю открыты их карточки. */
    public List<ContactOption> contactOptions(HubUserDetails user, Deal d) {
        Scope scope = access.require(user);
        return deals.contacts(java.util.stream.Stream.of(d.companyId(), d.partnerCompanyId()).filter(Objects::nonNull)
                .distinct().filter(c -> companies.company(scope, c).isPresent()).toList());
    }

    /** Сделка для правки связанным сервисом модуля: проверяет видимость и блокирует строку до конца транзакции. */
    @Transactional
    public Deal lockVisible(HubUserDetails user, long id) {
        return lock(access.require(user), id);
    }

    /** Обновляет сделку в поиске, когда в ленту писать нечего (правка или удаление комментария). */
    public void reindex(long deal) {
        publisher.publishEvent(new IndexedEntityChanged(SearchService.DEAL, deal));
    }

    /** Запись в ленту сделки от имени пользователя: история, уведомления подписчикам и поиск. */
    @Transactional
    public long record(HubUserDetails user, long id, EventKind kind, String details, String before, String after) {
        return event(user, id, kind, null, details, before, after);
    }

    @Transactional
    public void addParty(HubUserDetails user, long id, PartyForm f) {
        Deal d = lock(access.require(user), id);
        String name = clean(f.name());
        if (f.contactId() != null) {
            name = contactOptions(user, d).stream().filter(c -> c.id() == f.contactId()).findFirst()
                    .orElseThrow(() -> new CrmRuleException("crm.deal.error.contact")).name();
        }
        if (name.isEmpty()) {
            throw new CrmRuleException("crm.deal.error.party");
        }
        deals.addParty(id, name, f);
        event(user, id, EventKind.PARTY, null, name, "", clean(f.role()));
    }

    @Transactional
    public void removeParty(HubUserDetails user, long id, long party) {
        Scope scope = access.require(user);
        managerOf(scope, lock(scope, id));
        var current = deals.parties(id).stream().filter(p -> p.id() == party).findFirst().orElseThrow(DealService::notFound);
        deals.removeParty(id, party);
        event(user, id, EventKind.PARTY, null, "Убран участник: " + current.name(), "", "");
    }

    @Transactional
    public void addTask(HubUserDetails user, long id, TaskForm f) {
        Scope scope = access.require(user);
        Deal d = lock(scope, id);
        ensureActive(d);
        boolean allowed = f.assignee() == d.ownerId() || deals.members(id).stream().anyMatch(m -> m.id() == f.assignee())
                || f.assignee() == user.getId()
                || companies.scope(f.assignee()).filter(candidate -> candidate.leading() && candidate.team().equals(scope.team())).isPresent();
        if (!allowed) {
            throw new CrmRuleException("crm.deal.error.assignee");
        }
        long task = deals.addTask(id, f.assignee(), clean(f.title()), clean(f.description()), f.dueOn(), "BEFORE".equals(f.dueMode()) ? "BEFORE" : "ON_DAY");
        publisher.publishEvent(new DealTaskAssigned(id, task, clean(f.title()), f.assignee(), user.getId()));
        event(user, id, EventKind.TASK, null, f.title(), "", "");
        if (Boolean.TRUE.equals(f.next())) {
            deals.next(id, task);
            event(user, id, EventKind.NEXT, null, f.title(), d.nextTitle(), f.title());
        }
    }

    @Transactional
    public void markNext(HubUserDetails user, long id, long taskId) {
        Deal d = lock(access.require(user), id);
        ensureActive(d);
        Task task = task(id, taskId);
        if (!task.open()) {
            throw new CrmRuleException("crm.deal.error.taskClosed");
        }
        if (!Objects.equals(d.nextTaskId(), taskId)) {
            deals.next(id, taskId);
            event(user, id, EventKind.NEXT, null, "", d.nextTitle(), task.title());
        }
    }

    @Transactional
    public void complete(HubUserDetails user, long id, long taskId) {
        Scope scope = access.require(user);
        Deal d = lock(scope, id);
        ensureActive(d);
        Task task = task(id, taskId);
        if (!scope.leading() && task.assigneeId() != user.getId() && d.ownerId() != user.getId()) {
            throw new AccessDeniedException("Only a deal or task owner can complete the task");
        }
        if (task.open()) {
            deals.complete(id, taskId);
            if (Objects.equals(d.nextTaskId(), taskId)) {
                deals.next(id, null);
            }
            event(user, id, EventKind.TASK, null, "", task.title(), "");
        }
    }

    @Transactional
    public void addProposal(HubUserDetails user, long id, ProposalForm f) {
        lock(access.require(user), id);
        try {
            deals.addProposal(id, f);
        } catch (DuplicateKeyException ignored) {
            throw new CrmRuleException("crm.deal.error.proposal");
        }
        event(user, id, EventKind.PROPOSAL, f.sentOn(), f.edition(), "", "");
    }

    @Transactional
    public void confirm(HubUserDetails user, long id, long proposal, LocalDate date) {
        lock(access.require(user), id);
        var current = deals.proposals(id).stream().filter(p -> p.id() == proposal).findFirst().orElseThrow(DealService::notFound);
        if (date.isBefore(current.sentOn())) {
            throw new CrmRuleException("crm.deal.error.confirmDate");
        }
        if (!date.equals(current.confirmedOn())) {
            deals.confirm(id, proposal, date);
            event(user, id, EventKind.CONFIRMED, date, current.edition(), "", "");
        }
    }

    @Transactional
    public void addEvent(HubUserDetails user, long id, EventForm f) {
        lock(access.require(user), id);
        if (!MANUAL_EVENTS.contains(f.kind())) {
            throw new CrmRuleException("crm.deal.error.event");
        }
        event(user, id, f.kind(), f.eventOn(), f.text(), "", "");
    }

    public TransitionPreview preview(HubUserDetails user, long pipelineId, long dealId, long target) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
        pipelines.find(scope.team(), pipelineId, false).orElseThrow(DealService::notFound);
        Deal d = visible(scope, dealId);
        if (d.pipelineId() != pipelineId) {
            throw new CrmRuleException("crm.deal.error.pipeline");
        }
        ensureActive(d);
        List<Stage> stages = pipelines.stages(pipelineId, true).stream().filter(Stage::draftActive).toList();
        Rule rule = checkTransition(d, target, stages, pipelines.rules(pipelineId, true));
        return rule == null || rule.taskTitle().isBlank() ? new TransitionPreview("", null)
                : new TransitionPreview(rule.taskTitle(), workingDays(today(), rule.taskDays()));
    }

    public Map<Long, String> transitionBlocks(Card card) {
        Deal d = card.deal();
        Map<Long, String> result = new LinkedHashMap<>();
        if (d.state() == State.ACTIVE) {
            List<Rule> rules = pipelines.rules(d.pipelineId(), false);
            for (Stage target : card.stages()) {
                if (target.id() == d.stageId()) {
                    continue;
                }
                try {
                    checkTransition(d, target.id(), card.stages(), rules, card::proposals);
                } catch (CrmRuleException error) {
                    result.put(target.id(), error.code());
                }
            }
        }
        return result;
    }

    private Rule checkTransition(Deal d, long target, List<Stage> stages, List<Rule> rules) {
        return checkTransition(d, target, stages, rules, () -> deals.proposals(d.id()));
    }

    private Rule checkTransition(Deal d, long target, List<Stage> stages, List<Rule> rules,
                                 Supplier<List<Proposal>> proposals) {
        Stage from = stage(stages, d.stageId());
        Stage to = stage(stages, target);
        Rule rule = rules.stream().filter(r -> r.fromStage() == from.id() && r.toStage() == to.id())
                .findFirst().orElse(null);
        if (rule != null) {
            verifyRule(d, rule, proposals);
        } else if (stages.indexOf(to) != stages.indexOf(from) + 1) {
            throw new CrmRuleException("crm.deal.error.transition");
        }
        return rule;
    }

    private void verifyRule(Deal d, Rule rule, Supplier<List<Proposal>> proposals) {
        if (rule.needsNext() && deals.tasks(d.id()).stream().noneMatch(Task::open)) {
            throw new CrmRuleException("crm.deal.error.needNext");
        }
        if (rule.requiredField().isEmpty()) {
            return;
        }
        RequiredField field = RequiredField.valueOf(rule.requiredField());
        boolean present = switch (field) {
            case DESCRIPTION -> !d.description().isBlank();
            case SITE -> d.siteId() != null;
            case REGISTRATION_REF -> !d.registrationRef().isBlank();
            case PROPOSAL -> !proposals.get().isEmpty();
            case CONFIRMED_PROPOSAL -> proposals.get().stream().anyMatch(p -> p.confirmedOn() != null);
        };
        if (!present) {
            throw new CrmRuleException("crm.deal.error.need." + field.name());
        }
    }

    private void audit(HubUserDetails user, long id, String field, String before, String after) {
        if (!Objects.toString(before, "").equals(Objects.toString(after, ""))) {
            event(user, id, EventKind.UPDATED, null, field, before, after);
        }
    }

    private static String linesText(List<LineShare> lines) {
        return lines.stream().map(l -> l.code() + " " + l.share().stripTrailingZeros().toPlainString() + "%")
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private static Map<Long, java.math.BigDecimal> shares(DealForm f) {
        Map<Long, java.math.BigDecimal> result = new LinkedHashMap<>();
        f.chosenLines().forEach(line -> result.put(line, f.shareOf(line)));
        return result;
    }

    private void checkLines(DealForm f) {
        var chosen = f.chosenLines();
        if (chosen.isEmpty()) {
            return;
        }
        if (deals.knownLines(chosen) != chosen.size()) {
            throw new CrmRuleException("crm.deal.error.line");
        }
        java.math.BigDecimal total = java.math.BigDecimal.ZERO;
        for (Long line : chosen) {
            java.math.BigDecimal share = f.shareOf(line);
            if (share.signum() <= 0 || share.compareTo(java.math.BigDecimal.valueOf(100)) > 0) {
                throw new CrmRuleException("crm.deal.error.lineShare");
            }
            total = total.add(share);
        }
        if (total.compareTo(java.math.BigDecimal.valueOf(100)) != 0) {
            throw new CrmRuleException("crm.deal.error.lineTotal");
        }
    }

    private void checkForm(Scope scope, DealForm f, Deal original) {
        if (f.category() == ManagerCategory.COMMIT && (f.expectedPaymentOn() == null || f.amount() == null)) {
            throw new CrmRuleException("crm.deal.error.commit");
        }
        checkLines(f);
        if (original == null || f.companyId() != original.companyId()) {
            companies.company(scope, f.companyId()).orElseThrow(DealService::notFound);
            if (companies.projectsForbidden(f.companyId())) {
                throw new CrmRuleException("crm.deal.error.projectsForbidden");
            }
        }
        if (f.siteId() != null && companies.sites(f.companyId()).stream().noneMatch(s -> s.id() == f.siteId())) {
            throw new CrmRuleException("crm.error.site");
        }
        if ((f.amount() == null) != clean(f.currency()).isEmpty()) {
            throw new CrmRuleException("crm.deal.error.currency");
        }
        if (original == null || original.ownerId() != f.ownerId()) {
            if (!scope.leading() && scope.userId() != f.ownerId()) {
                throw new CrmRuleException("crm.deal.error.owner");
            }
            companies.manager(scope.team(), f.ownerId()).orElseThrow(() -> new CrmRuleException("crm.error.manager"));
        }
    }

    private Pipeline pipeline(Scope scope, long id, boolean lock) {
        return pipelines.find(scope.team(), id, lock).filter(Pipeline::published).orElseThrow(DealService::notFound);
    }

    private static Stage stage(List<Stage> stages, long id) {
        return stages.stream().filter(s -> s.id() == id).findFirst()
                .orElseThrow(() -> new CrmRuleException("crm.deal.error.transition"));
    }

    @Transactional
    public void setFlag(HubUserDetails user, long id, String flag) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM leader required");
        }
        if (!List.of("NONE", "YELLOW", "RED").contains(flag)) {
            throw new IllegalArgumentException("Invalid flag");
        }
        Deal deal = lock(scope, id);
        if (!flag.equals(deal.flag())) {
            deals.setFlag(id, flag);
            event(user, id, EventKind.UPDATED, null, "Флажок", deal.flag(), flag);
        }
    }

    private Deal lock(Scope scope, long id) {
        visible(scope, id);
        deals.lock(id);
        return visible(scope, id);
    }

    private Deal visible(Scope scope, long id) {
        return deals.find(scope, id).orElseThrow(DealService::notFound);
    }

    private Task task(long id, long task) {
        return deals.task(id, task).orElseThrow(DealService::notFound);
    }

    private static void managerOf(Scope scope, Deal d) {
        if (!scope.leading() && scope.userId() != d.ownerId()) {
            throw new AccessDeniedException("CRM deal owner required");
        }
    }

    private static void ensureActive(Deal d) {
        if (d.state() != State.ACTIVE) {
            throw new CrmRuleException("crm.deal.error.state");
        }
    }

    private static void checkVersion(Deal d, Long version) {
        if (!Objects.equals(d.version(), version)) {
            throw new CrmRuleException("crm.error.stale");
        }
    }

    private static LocalDate workingDays(LocalDate date, int days) {
        var weekend = EnumSet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        while (days > 0) {
            date = date.plusDays(1);
            if (!weekend.contains(date.getDayOfWeek())) {
                days--;
            }
        }
        return date;
    }

    private void diff(HubUserDetails user, long deal, EventKind kind, String before, String after) {
        if (!Objects.equals(before, after)) {
            event(user, deal, kind, null, "", before, after);
        }
    }

    private long event(HubUserDetails user, long deal, EventKind kind, LocalDate day, String details, String before, String after) {
        long id = deals.event(deal, kind, user.getUsername(), day, details, before, after);
        publisher.publishEvent(new DealChanged(deal, kind, user.getId(), clean(details), clean(before), clean(after)));
        publisher.publishEvent(new IndexedEntityChanged(SearchService.DEAL, deal));
        return id;
    }

    private static String location(Deal d) {
        return d.siteName() == null ? d.companyName() : d.companyName() + " / " + d.siteName();
    }

    private static String registration(Deal d) {
        return (d.registrationRef() + " " + d.registrationStatus() + " "
                + Objects.toString(d.registrationUntil(), "")).strip();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
