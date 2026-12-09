package ru.eltex.producthub.crm.service;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import ru.eltex.producthub.crm.repo.CrmNotificationRepository;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.crm.repo.DealRepository;
import ru.eltex.producthub.notify.domain.ObjectRef;
import ru.eltex.producthub.notify.service.NotificationObjects;

/**
 * Сделки и компании для уведомлений и подписок. Видимость та же, что в CRM: руководитель видит всю команду,
 * менеджер - свои сделки (ответственный или в команде сделки) и компании, где он ответственный.
 */
@Component
public class CrmNotificationObjects implements NotificationObjects {

    private final CrmAccess access;
    private final CrmRepository companies;
    private final DealRepository deals;
    private final CrmNotificationRepository repo;

    public CrmNotificationObjects(CrmAccess access, CrmRepository companies, DealRepository deals, CrmNotificationRepository repo) {
        this.access = access;
        this.companies = companies;
        this.deals = deals;
        this.repo = repo;
    }

    @Override
    public String typePrefix() {
        return "CRM_";
    }

    @Override
    public boolean availableToCurrentUser() {
        return access.canOpen();
    }

    @Override
    public boolean supports(String objectType) {
        return ObjectRef.CRM_DEAL.equals(objectType) || ObjectRef.CRM_COMPANY.equals(objectType);
    }

    @Override
    public boolean canSee(long userId, String objectType, long objectId) {
        return companies.scope(userId).map(scope -> ObjectRef.CRM_DEAL.equals(objectType)
                ? deals.find(scope, objectId).isPresent()
                : companies.company(scope, objectId).isPresent()).orElse(false);
    }

    @Override
    public Optional<String> label(String objectType, long objectId) {
        return ObjectRef.CRM_DEAL.equals(objectType) ? repo.dealName(objectId) : repo.companyName(objectId);
    }

    @Override
    public String url(String objectType, long objectId) {
        return (ObjectRef.CRM_DEAL.equals(objectType) ? "/crm/deals/" : "/crm/companies/") + objectId;
    }

    @Override
    public Set<Long> responsible(String objectType, long objectId) {
        return ObjectRef.CRM_DEAL.equals(objectType) ? repo.dealPeople(objectId) : repo.companyPeople(objectId);
    }
}
