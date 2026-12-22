package ru.eltex.producthub.crm.service;

import java.util.List;
import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.common.AuditAction;
import ru.eltex.producthub.common.AuditService;
import ru.eltex.producthub.common.IndexedEntityChanged;
import ru.eltex.producthub.crm.domain.CrmData.Company;
import ru.eltex.producthub.crm.domain.CrmData.CompanyRef;
import ru.eltex.producthub.crm.domain.CrmData.Detail;
import ru.eltex.producthub.crm.domain.CrmData.Dictionaries;
import ru.eltex.producthub.crm.domain.CrmData.DictionaryKind;
import ru.eltex.producthub.crm.domain.CrmData.HistoryPage;
import ru.eltex.producthub.crm.domain.CrmData.Holding;
import ru.eltex.producthub.crm.domain.CrmData.Manager;
import ru.eltex.producthub.crm.domain.CrmData.PersonOption;
import ru.eltex.producthub.crm.domain.CrmData.Profile;
import ru.eltex.producthub.crm.domain.CrmData.ProspectRow;
import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.CrmData.Site;
import ru.eltex.producthub.crm.domain.CrmForms.AssignmentForm;
import ru.eltex.producthub.crm.domain.CrmForms.CompanyForm;
import ru.eltex.producthub.crm.domain.CrmForms.ContactForm;
import ru.eltex.producthub.crm.domain.CrmForms.Filter;
import ru.eltex.producthub.crm.domain.CrmForms.FlagsForm;
import ru.eltex.producthub.crm.domain.CrmForms.LegalForm;
import ru.eltex.producthub.crm.domain.CrmForms.ProfileForm;
import ru.eltex.producthub.crm.domain.CrmForms.SiteForm;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.search.service.SearchService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;

@Service
@Transactional(readOnly = true)
public class CrmCompanyService {

    static final String ENTITY = "CRM_COMPANY";
    private static final String ENTITY_REF = "COMPANY";
    private static final String GENERAL_DIRECTION = "Общее";
    private final CrmRepository repo;
    private final CrmAccess access;
    private final AuditService audit;
    private final ApplicationEventPublisher publisher;

    public CrmCompanyService(CrmRepository repo, CrmAccess access, AuditService audit, ApplicationEventPublisher publisher) {
        this.publisher = publisher;
        this.repo = repo;
        this.access = access;
        this.audit = audit;
    }

    public Page<Company> list(HubUserDetails user, Filter filter, int page, boolean descending) {
        return repo.list(access.require(user), filter, PageRequest.of(page, 25), descending);
    }

    public Company company(HubUserDetails user, long id) {
        return visible(access.require(user), id);
    }

    public Detail detail(HubUserDetails user, long id) {
        Scope scope = access.require(user);
        return new Detail(visible(scope, id), repo.legalEntities(id), repo.sites(id), repo.contacts(scope, id),
                repo.assignments(id), audit.history(ENTITY, id, 30), repo.profile(id), repo.holding(scope, id),
                repo.externalRefs(ENTITY_REF, id));
    }

    /** Полная история изменений компании, страницами по 50 записей. */
    public HistoryPage history(HubUserDetails user, long id, int page) {
        company(user, id);
        int size = 50;
        long total = audit.count(ENTITY, id);
        int safe = Math.max(0, Math.min(page, (int) Math.max(0, (total - 1) / size)));
        return new HistoryPage(audit.history(ENTITY, id, safe, size), safe, total, size);
    }

    /** Если компания слита в другую и пользователь видит целевую, возвращает ее id для перенаправления. */
    public java.util.Optional<Long> mergedTarget(HubUserDetails user, long id) {
        Scope scope = access.require(user);
        return repo.mergedInto(id).filter(target -> repo.company(scope, target).isPresent());
    }

    public Profile profile(HubUserDetails user, long id) {
        company(user, id);
        return repo.profile(id);
    }

    public Holding holdingOptions(HubUserDetails user, long id) {
        return repo.holding(access.require(user), id);
    }

    public List<CompanyRef> otherCompanies(HubUserDetails user, long id) {
        return repo.otherCompanies(access.require(user), id);
    }

    public boolean leads(HubUserDetails user) {
        return access.require(user).leading();
    }

    public List<PersonOption> peopleElsewhere(HubUserDetails user, long id) {
        return repo.peopleElsewhere(access.require(user), id);
    }

    public List<ProspectRow> prospects(HubUserDetails user, String level) {
        return repo.prospects(access.require(user), level);
    }

    @Transactional
    public void editProfile(HubUserDetails user, long id, ProfileForm form) {
        Scope scope = access.require(user);
        Company company = lockVisible(scope, id);
        Profile before = repo.profile(id);
        if (!form.kpp().equals(before.kpp()) || !form.ogrn().equals(before.ogrn())) {
            repo.sameRequisites(scope.team(), company.inn(), form.kpp(), form.ogrn(), id).ifPresent(matchId -> {
                throw new CrmRuleException("crm.error.duplicateRequisites", repo.company(scope, matchId).orElse(null));
            });
        }
        if (!repo.updateProfile(id, form)) {
            throw new CrmRuleException("crm.error.stale");
        }
        String login = user.getUsername();
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "fullName", before.fullName(), form.fullName(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "shortName", before.shortName(), form.shortName(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "kpp", before.kpp(), form.kpp(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "ogrn", before.ogrn(), form.ogrn(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "country", before.country(), form.country(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "macroregion", before.macroregion(), form.macroregion(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "locality", before.locality(), form.locality(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "activityType", before.activityType(), form.activityType(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "priceLevel", before.priceLevel(), form.priceLevel(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "workTerms", before.workTerms(), form.workTerms(), login, null);
    }

    /** Черный список, архив и запрет регистрации проектов ставит только руководитель. */
    @Transactional
    public void editFlags(HubUserDetails user, long id, FlagsForm form) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
        lockVisible(scope, id);
        Profile before = repo.profile(id);
        FlagsForm next = new FlagsForm(form.blacklisted(), form.blacklisted() ? form.blacklistReason() : "", form.archived(),
                form.projectsForbidden(), form.projectsForbidden() ? form.projectsForbiddenReason() : "", form.version());
        if (!repo.updateFlags(id, next)) {
            throw new CrmRuleException("crm.error.stale");
        }
        String login = user.getUsername();
        audit.recordChange(ENTITY, id, AuditAction.STATUS_CHANGE, "blacklisted", before.blacklisted(), next.blacklisted(), login, note(next.blacklistReason()));
        audit.recordChange(ENTITY, id, AuditAction.STATUS_CHANGE, "archived", before.archived(), next.archived(), login, null);
        audit.recordChange(ENTITY, id, AuditAction.STATUS_CHANGE, "projectsForbidden", before.projectsForbidden(), next.projectsForbidden(),
                login, note(next.projectsForbiddenReason()));
    }

    private static String note(String reason) {
        return reason.isEmpty() ? null : reason.length() > 190 ? reason.substring(0, 190) : reason;
    }

    @Transactional
    public void setParent(HubUserDetails user, long id, Long parent) {
        Scope scope = access.require(user);
        requireLead(scope);
        Company company = lockVisible(scope, id);
        Long before = repo.parentOf(id).orElse(null);
        if (parent != null) {
            Company target = visible(scope, parent);
            if (parent == id || isAncestor(id, parent)) {
                throw new CrmRuleException("crm.error.holdingLoop");
            }
            audit.recordChange(ENTITY, id, AuditAction.UPDATE, "parent", before == null ? null : name(scope, before), target.name(), user.getUsername(), null);
        } else {
            audit.recordChange(ENTITY, id, AuditAction.UPDATE, "parent", before == null ? null : name(scope, before), null, user.getUsername(), null);
        }
        repo.setParent(id, parent);
    }

    private boolean isAncestor(long candidate, long of) {
        Long cursor = of;
        for (int i = 0; i < 50 && cursor != null; i++) {
            if (cursor == candidate) {
                return true;
            }
            cursor = repo.parentOf(cursor).orElse(null);
        }
        return false;
    }

    private String name(Scope scope, long id) {
        return repo.company(scope, id).map(Company::name).orElse("#" + id);
    }

    @Transactional
    public void addRelated(HubUserDetails user, long id, long other) {
        Scope scope = access.require(user);
        requireLead(scope);
        lockVisible(scope, id);
        Company target = visible(scope, other);
        if (other == id) {
            throw new CrmRuleException("crm.error.holdingLoop");
        }
        if (repo.relationExists(id, other)) {
            return;
        }
        repo.addRelation(id, other);
        audit.record(ENTITY, id, AuditAction.UPDATE, "related", null, target.name(), user.getUsername(), null);
    }

    @Transactional
    public void removeRelated(HubUserDetails user, long id, long other) {
        Scope scope = access.require(user);
        requireLead(scope);
        lockVisible(scope, id);
        if (repo.removeRelation(id, other)) {
            audit.record(ENTITY, id, AuditAction.UPDATE, "related", name(scope, other), null, user.getUsername(), null);
        }
    }

    /** Слияние дублей: все данные компании id переезжают в target, карточка id скрывается и ведет на target. */
    @Transactional
    public void merge(HubUserDetails user, long id, long target, long version) {
        Scope scope = access.require(user);
        requireLead(scope);
        if (id == target) {
            throw new CrmRuleException("crm.error.mergeSelf");
        }
        Company source = lockVisible(scope, id);
        Company destination = visible(scope, target);
        repo.lock(target);
        if (source.version() != version) {
            throw new CrmRuleException("crm.error.stale");
        }
        // Нельзя слить головную организацию в собственную дочернюю: сначала связь холдинга снимается.
        if (isAncestor(id, target)) {
            repo.setParent(target, repo.parentOf(id).orElse(null));
        }
        repo.mergeInto(id, target);
        reindexDeals(target);
        audit.record(ENTITY, target, AuditAction.UPDATE, "merge", source.name(), destination.name(), user.getUsername(), "слита компания #" + id);
        audit.record(ENTITY, id, AuditAction.UPDATE, "mergedInto", null, destination.name(), user.getUsername(), "в компанию #" + target);
    }

    /** Название компании хранится в поиске вместе со сделками. */
    private void reindexDeals(long company) {
        repo.dealIds(company).forEach(deal -> publisher.publishEvent(new IndexedEntityChanged(SearchService.DEAL, deal)));
    }

    private static void requireLead(Scope scope) {
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
    }

    public List<Site> sites(HubUserDetails user, long id) {
        company(user, id);
        return repo.sites(id);
    }

    public List<Manager> managers(HubUserDetails user) {
        Scope scope = access.require(user);
        return scope.leading() ? repo.managers(scope.team())
                : List.of(new Manager(user.getId(), user.getFullName(), user.getUsername()));
    }

    /** Значения справочников команды для выпадающих списков формы и фильтров. */
    public Dictionaries dictionaries(HubUserDetails user) {
        return repo.dictionaries(access.require(user).team());
    }

    /** Новые значения справочников заводит только руководитель (роль HEAD из LDAP). */
    public boolean canExtendDictionaries(HubUserDetails user) {
        access.require(user);
        return user.getRoles().contains(Role.HEAD);
    }

    @Transactional
    public long addCompany(HubUserDetails user, CompanyForm submitted) {
        Scope scope = access.require(user);
        CompanyForm form = dictionaryValues(user, scope, submitted, null);
        checkName(scope, form, 0);
        checkInn(scope, form, 0);
        long id = repo.addCompany(scope.team(), form);
        if (!scope.leading()) {
            repo.addAssignment(id, 0, GENERAL_DIRECTION, scope.userId());
        }
        record(user, id, AuditAction.CREATE, "company", null, form.name(), null);
        return id;
    }

    @Transactional
    public void editCompany(HubUserDetails user, long id, CompanyForm submitted) {
        Scope scope = access.require(user);
        Company before = lockVisible(scope, id);
        CompanyForm form = dictionaryValues(user, scope, submitted, before);
        if (!before.name().equals(form.name())) {
            checkName(scope, form, id);
        }
        if (!before.inn().equals(form.inn())) {
            checkInn(scope, form, id);
        }
        if (!repo.updateCompany(id, form)) {
            throw new CrmRuleException("crm.error.stale");
        }
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "name", before.name(), form.name(), user.getUsername(), null);
        if (!before.name().equals(form.name())) {
            reindexDeals(id);
        }
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "inn", before.inn(), form.inn(), user.getUsername(), null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "category", before.category(), form.category(), user.getUsername(), null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "region", before.region(), form.region(), user.getUsername(), null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "industry", before.industry(), form.industry(), user.getUsername(), null);
        audit.recordChange(ENTITY, id, AuditAction.UPDATE, "channel", before.channel(), form.channel(), user.getUsername(), null);
    }

    @Transactional
    public void addLegal(HubUserDetails user, long id, LegalForm form) {
        Scope scope = access.require(user);
        lockVisible(scope, id);
        repo.legalDuplicate(form).ifPresent(legal -> {
            Company match = repo.company(scope, legal.companyId()).orElse(null);
            throw new CrmRuleException(match == null ? "crm.error.identifierUnavailable" : "crm.error.duplicateIdentifier", match);
        });
        try {
            repo.addLegal(id, form);
        } catch (DuplicateKeyException ignored) {
            throw new CrmRuleException("crm.error.identifierUnavailable");
        }
        record(user, id, AuditAction.CREATE, "legal", null, form.name(), null);
    }

    @Transactional
    public void addSite(HubUserDetails user, long id, SiteForm form) {
        lockVisible(access.require(user), id);
        repo.addSite(id, form);
        record(user, id, AuditAction.CREATE, "site", null, form.name(), null);
    }

    public ContactForm contactForm(HubUserDetails user, long id, long contactId) {
        company(user, id);
        var existing = repo.contact(id, contactId).orElseThrow(CrmCompanyService::notFound);
        return new ContactForm(existing.name(), existing.position(), existing.email(), existing.phone(),
                repo.contactSiteIds(id, contactId), existing.version(), existing.personId(), existing.prospect());
    }

    @Transactional
    public void saveContact(HubUserDetails user, long id, Long contactId, ContactForm form) {
        lockVisible(access.require(user), id);
        List<Long> selected = form.siteIds().stream().distinct().toList();
        if (!repo.sites(id).stream().map(Site::id).toList().containsAll(selected)) {
            throw new CrmRuleException("crm.error.site");
        }
        Scope scope = access.require(user);
        if (form.personId() != null && (!repo.personInTeam(scope.team(), form.personId())
                || repo.peopleElsewhere(scope, id).stream().noneMatch(p -> p.id() == form.personId()))) {
            throw new CrmRuleException("crm.error.person");
        }
        long contact;
        if (contactId == null) {
            contact = repo.addContact(id, form);
            repo.setContactPerson(id, contact, form.personId() != null ? form.personId() : repo.addPerson(scope.team(), form.name()));
            record(user, id, AuditAction.CREATE, "contact", null, form.name(), null);
            if (!form.prospect().isEmpty()) {
                repo.setProspect(id, contact, form.prospect());
                record(user, id, AuditAction.UPDATE, "prospect", null, form.prospect(), form.name());
            }
        } else {
            var existing = repo.contact(id, contactId).orElseThrow(CrmCompanyService::notFound);
            if (!repo.updateContact(id, contactId, form)) {
                throw new CrmRuleException("crm.error.stale");
            }
            contact = contactId;
            record(user, id, AuditAction.UPDATE, "contact", existing.name(), form.name(), null);
            if (form.personId() != null && !form.personId().equals(existing.personId())) {
                repo.setContactPerson(id, contact, form.personId());
            }
            if (!existing.prospect().equals(form.prospect())) {
                repo.setProspect(id, contact, form.prospect());
                record(user, id, AuditAction.UPDATE, "prospect", existing.prospect(), form.prospect(), form.name());
            }
        }
        repo.replaceContactSites(id, contact, selected);
    }

    @Transactional
    public void assign(HubUserDetails user, long id, AssignmentForm form) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
        lockVisible(scope, id);
        String siteName = form.scopeId() == 0 ? null : repo.sites(id).stream()
                .filter(site -> site.id() == form.scopeId()).map(Site::name).findFirst()
                .orElseThrow(() -> new CrmRuleException("crm.error.site"));
        Manager next = repo.manager(scope.team(), form.userId())
                .orElseThrow(() -> new CrmRuleException("crm.error.manager"));
        var previous = repo.assignment(id, form.scopeId(), form.direction()).orElse(null);
        if (!Objects.equals(previous == null ? null : previous.userId(), form.previousUserId())) {
            throw new CrmRuleException("crm.error.assignmentChanged");
        }
        if (previous != null && previous.userId() == next.id()) {
            return;
        }
        if (previous == null) {
            repo.addAssignment(id, form.scopeId(), form.direction(), next.id());
        } else {
            repo.changeAssignment(id, form.scopeId(), form.direction(), next.id());
        }
        String note = siteName == null ? form.direction() : form.direction() + " / " + siteName;
        record(user, id, AuditAction.UPDATE, "assignment", previous == null ? null : previous.auditLabel(),
                next.auditLabel(), note);
    }

    private void checkName(Scope scope, CompanyForm form, long excluding) {
        if (!Boolean.TRUE.equals(form.confirmName())) {
            repo.sameName(scope, form.name(), excluding)
                    .ifPresent(match -> { throw new CrmRuleException("crm.error.duplicateName", match); });
        }
    }

    private void checkInn(Scope scope, CompanyForm form, long excluding) {
        if (form.inn().isEmpty() || Boolean.TRUE.equals(form.confirmInn())) {
            return;
        }
        repo.sameInn(scope.team(), form.inn(), excluding).ifPresent(matchId -> {
            // Ссылку показываем, только если пользователь видит найденную компанию.
            throw new CrmRuleException("crm.error.duplicateInn", repo.company(scope, matchId).orElse(null));
        });
    }

    /**
     * Приводит справочные поля к значениям справочника команды. Руководитель может ввести новое значение, и оно
     * попадет в справочник. Остальные выбирают из списка; прежнее значение карточки можно оставить как есть.
     */
    private CompanyForm dictionaryValues(HubUserDetails user, Scope scope, CompanyForm form, Company before) {
        boolean extend = user.getRoles().contains(Role.HEAD);
        String[] values = new String[DictionaryKind.values().length];
        for (DictionaryKind kind : DictionaryKind.values()) {
            String value = form.value(kind);
            if (!value.isEmpty()) {
                var known = repo.dictionaryValue(scope.team(), kind, value);
                if (known.isPresent()) {
                    value = known.get();
                } else if (extend) {
                    repo.addDictionaryValue(scope.team(), kind, value);
                } else if (before == null || !value.equalsIgnoreCase(previous(before, kind))) {
                    throw new CrmRuleException("crm.error.dictionary." + kind.name());
                }
            }
            values[kind.ordinal()] = value;
        }
        return form.withDictionaryValues(values[DictionaryKind.CATEGORY.ordinal()], values[DictionaryKind.REGION.ordinal()],
                values[DictionaryKind.INDUSTRY.ordinal()], values[DictionaryKind.CHANNEL.ordinal()]);
    }

    private static String previous(Company company, DictionaryKind kind) {
        return switch (kind) {
            case CATEGORY -> company.category();
            case REGION -> company.region();
            case INDUSTRY -> company.industry();
            case CHANNEL -> company.channel();
        };
    }

    private Company lockVisible(Scope scope, long id) {
        visible(scope, id);
        repo.lock(id);
        return visible(scope, id);
    }

    private Company visible(Scope scope, long id) {
        return repo.company(scope, id).orElseThrow(CrmCompanyService::notFound);
    }

    private void record(HubUserDetails user, long id, AuditAction action, String field, String oldValue, String newValue, String note) {
        audit.record(ENTITY, id, action, field, oldValue, newValue, user.getUsername(), note);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
