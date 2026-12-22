package ru.eltex.producthub.crm.service;

import static ru.eltex.producthub.crm.domain.DealForms.clean;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.common.AuditAction;
import ru.eltex.producthub.common.AuditService;
import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.domain.DealData.MarketingEvent;
import ru.eltex.producthub.crm.domain.DealData.Option;
import ru.eltex.producthub.crm.domain.DealForms.MarketingForm;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.crm.repo.DealExtrasRepository;
import ru.eltex.producthub.crm.repo.DealExtrasRepository.MarketingTarget;
import ru.eltex.producthub.security.HubUserDetails;

/** Маркетинговые мероприятия: список ведет руководитель, к сделке и компании привязывает любой, кто их видит. */
@Service
@Transactional(readOnly = true)
public class MarketingEventService {

    private final DealExtrasRepository repo;
    private final CrmRepository companies;
    private final DealService deals;
    private final CrmAccess access;
    private final AuditService audit;

    public MarketingEventService(DealExtrasRepository repo, CrmRepository companies, DealService deals, CrmAccess access,
                                 AuditService audit) {
        this.repo = repo;
        this.companies = companies;
        this.deals = deals;
        this.access = access;
        this.audit = audit;
    }

    /** Привязанные мероприятия и те, что еще можно привязать. */
    public record Links(List<Option> linked, List<Option> available) {
    }

    public List<MarketingEvent> all(HubUserDetails user) {
        return repo.marketingEvents(access.require(user).team());
    }

    public List<Option> options(HubUserDetails user) {
        return repo.marketingOptions(access.require(user).team(), false);
    }

    public Links links(HubUserDetails user, MarketingTarget target, long id) {
        Scope scope = check(user, target, id);
        List<Option> linked = repo.linkedMarketing(target, id);
        return new Links(linked, repo.marketingOptions(scope.team(), true).stream().filter(o -> !linked.contains(o)).toList());
    }

    @Transactional
    public void add(HubUserDetails user, MarketingForm form) {
        Scope scope = lead(user);
        if (repo.marketingNameTaken(scope.team(), clean(form.name()))) {
            throw new CrmRuleException("crm.marketing.error.name");
        }
        repo.addMarketingEvent(scope.team(), clean(form.name()), form.heldOn(), clean(form.place()));
    }

    @Transactional
    public void setActive(HubUserDetails user, long id, boolean active) {
        if (repo.activateMarketingEvent(lead(user).team(), id, active) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    @Transactional
    public void link(HubUserDetails user, MarketingTarget target, long id, long event) {
        lock(user, target, id);
        Links links = links(user, target, id);
        if (links.linked().stream().anyMatch(o -> o.id() == event)) {
            return;
        }
        Option chosen = links.available().stream().filter(o -> o.id() == event).findFirst()
                .orElseThrow(() -> new CrmRuleException("crm.marketing.error.choose"));
        repo.linkMarketing(target, id, event);
        record(user, target, id, null, chosen.name());
    }

    @Transactional
    public void unlink(HubUserDetails user, MarketingTarget target, long id, long event) {
        lock(user, target, id);
        Option chosen = links(user, target, id).linked().stream().filter(o -> o.id() == event).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        repo.unlinkMarketing(target, id, event);
        record(user, target, id, chosen.name(), null);
    }

    private void record(HubUserDetails user, MarketingTarget target, long id, String before, String after) {
        if (target == MarketingTarget.DEAL) {
            deals.record(user, id, EventKind.MARKETING, "", before, after);
        } else {
            audit.record(CrmCompanyService.ENTITY, id, AuditAction.UPDATE, "marketing", before, after, user.getUsername(), null);
        }
    }

    private void lock(HubUserDetails user, MarketingTarget target, long id) {
        check(user, target, id);
        if (target == MarketingTarget.DEAL) {
            deals.lockVisible(user, id);
        } else {
            companies.lock(id);
        }
    }

    private Scope check(HubUserDetails user, MarketingTarget target, long id) {
        Scope scope = access.require(user);
        if (target == MarketingTarget.DEAL) {
            deals.deal(user, id);
        } else if (companies.company(scope, id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return scope;
    }

    private Scope lead(HubUserDetails user) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
        return scope;
    }
}
