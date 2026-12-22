package ru.eltex.producthub.mail.service;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.crm.domain.CrmData.Company;
import ru.eltex.producthub.crm.domain.CrmData.Contact;
import ru.eltex.producthub.crm.domain.DealData.Deal;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.crm.service.CompanyMapService;
import ru.eltex.producthub.crm.service.CrmAccess;
import ru.eltex.producthub.crm.service.CrmCompanyService;
import ru.eltex.producthub.crm.service.DealService;
import ru.eltex.producthub.mail.domain.MailTemplate;
import ru.eltex.producthub.mail.domain.MailText;
import ru.eltex.producthub.security.HubUserDetails;

/** Готовит письмо из карточки компании или сделки: получатели, сделка для подстановки, текст по шаблону. */
@Service
public class MailComposeService {

    private static final MailTemplate BLANK = new MailTemplate(0, null, "", "", "{Имя}, добрый день!\n\n\n\n{Подпись}");

    /** Сделка, которую можно подставить в письмо. */
    public record DealRef(long id, String name) {
    }

    private final CrmAccess access;
    private final CrmRepository crm;
    private final CrmCompanyService companies;
    private final CompanyMapService maps;
    private final DealService deals;
    private final MailTemplateService templates;

    public MailComposeService(CrmAccess access, CrmRepository crm, CrmCompanyService companies, CompanyMapService maps,
                              DealService deals, MailTemplateService templates) {
        this.access = access;
        this.crm = crm;
        this.companies = companies;
        this.maps = maps;
        this.deals = deals;
        this.templates = templates;
    }

    public Deal deal(HubUserDetails user, long id) {
        return deals.deal(user, id);
    }

    /** Контакты компании с почтой. Если сделка видна, а компания нет, контакты не раскрываются. */
    public List<Contact> recipients(HubUserDetails user, long company) {
        if (crm.company(access.require(user), company).isEmpty()) {
            return List.of();
        }
        return crm.contacts(null, company).stream().filter(c -> c.email() != null && !c.email().isBlank()).toList();
    }

    public List<DealRef> activeDeals(HubUserDetails user, long company) {
        return maps.activeDeals(user, company).stream().map(d -> new DealRef(d.id(), d.name())).toList();
    }

    /** Письмо контакту компании. Без шаблона - приветствие и подпись. */
    public MailText text(HubUserDetails user, long companyId, long contactId, Long dealId, Long templateId) {
        Company company = companies.company(user, companyId);
        Contact contact = recipients(user, companyId).stream().filter(c -> c.id() == contactId).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Deal deal = dealId == null ? null : deals.deal(user, dealId);
        if (deal != null && deal.companyId() != companyId) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        MailTemplate template = templateId == null ? BLANK : templates.get(user, templateId);
        return MailText.of(template.subject(), template.body(), contact.email(), contact.name(), company.name(),
                deal == null ? null : deal.name(), user.getFullName());
    }
}
