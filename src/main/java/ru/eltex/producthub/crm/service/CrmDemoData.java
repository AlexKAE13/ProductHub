package ru.eltex.producthub.crm.service;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.domain.CrmData.DictionaryKind;
import ru.eltex.producthub.crm.domain.CrmData.SiteKind;
import ru.eltex.producthub.crm.domain.CrmForms.CompanyForm;
import ru.eltex.producthub.crm.domain.CrmForms.ContactForm;
import ru.eltex.producthub.crm.domain.CrmForms.LegalForm;
import ru.eltex.producthub.crm.domain.CrmForms.SiteForm;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.security.Role;
import ru.eltex.producthub.security.User;
import ru.eltex.producthub.security.UserRepository;

@Component
@Profile("dev")
@Order(10)
@ConditionalOnProperty(name = "producthub.crm.demo", havingValue = "true")
public class CrmDemoData implements ApplicationRunner {

    private static final String TEAM = "crm-demo";
    private final JdbcTemplate db;
    private final CrmRepository repo;
    private final UserRepository users;

    public CrmDemoData(JdbcTemplate db, CrmRepository repo, UserRepository users) {
        this.db = db;
        this.repo = repo;
        this.users = users;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (Boolean.TRUE.equals(db.queryForObject("select exists (select 1 from crm_team where code = ?)", Boolean.class, TEAM))) {
            return;
        }
        db.update("insert into crm_team (code) values (?)", TEAM);
        long first = join(users.findByLogin("sales").orElseThrow(), false);
        join(users.findByLogin("head").orElseThrow(), true);
        User colleague = new User("crm-demo-sales", "Тест Менеджер CRM 2", "crm-demo-sales@example.test");
        colleague.getRoles().add(Role.SALES);
        long second = join(users.saveAndFlush(colleague), false);

        long company = repo.addCompany(TEAM, demoCompany(new CompanyForm("Северный Контур (демо)", "", "Заказчик",
                "Сибирь", "Промышленность", "Прямой", null, false, false)));
        repo.addLegal(company, new LegalForm("ООО Северный Контур (демо)", "RU", "ИНН", "0000000001", ""));
        long branch = repo.addSite(company, new SiteForm(SiteKind.BRANCH, "Сибирский филиал", "Новосибирск", ""));
        long site = repo.addSite(company, new SiteForm(SiteKind.SITE, "Площадка Северная", "Новосибирск", ""));
        long contact = repo.addContact(company, new ContactForm("Тестовый контакт", "Руководитель ИТ",
                "contact@example.test", "", List.of(), null));
        repo.setContactPerson(company, contact, repo.addPerson(TEAM, "Тестовый контакт"));
        repo.replaceContactSites(company, contact, List.of(branch, site));
        repo.addAssignment(company, 0, "Wi-Fi", first);
        repo.addAssignment(company, 0, "ШПД", second);

        long other = repo.addCompany(TEAM, demoCompany(new CompanyForm("Орион Проект (демо)", "", "Интегратор",
                "Урал", "Телеком", "Партнерский", null, false, false)));
        repo.addLegal(other, new LegalForm("ООО Орион Проект (демо)", "RU", "ИНН", "0000000002", ""));
        repo.addAssignment(other, 0, "ШПД", second);
    }

    /** Значения демо-компаний попадают в справочники так же, как миграция переносит их из настоящих данных. */
    private CompanyForm demoCompany(CompanyForm form) {
        for (DictionaryKind kind : DictionaryKind.values()) {
            if (!form.value(kind).isEmpty() && repo.dictionaryValue(TEAM, kind, form.value(kind)).isEmpty()) {
                repo.addDictionaryValue(TEAM, kind, form.value(kind));
            }
        }
        return form;
    }

    private long join(User user, boolean leading) {
        db.update("insert into crm_member (user_id, team_code, is_lead) values (?, ?, ?)", user.getId(), TEAM, leading);
        return user.getId();
    }
}
