package ru.eltex.producthub.crm.repo;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.crm.domain.CrmData.Scope;

/** Контакты CRM по адресу почты. Только из компаний, которые видит пользователь. */
@Repository
public class AddressBookRepository {

    public record Person(long contactId, String name, String email, long companyId, String companyName) {
    }

    private static final String SELECT = """
            select k.id contact_id, k.name, lower(k.email) email, c.id company_id, c.name company_name
            from crm_contact k join crm_company c on c.id = k.company_id
            where c.team_code = :team and c.deleted = false and k.email <> ''
              and (:leading = true or exists (select 1 from crm_assignment a where a.company_id = c.id and a.user_id = :viewer))
            """;

    private final JdbcClient db;

    public AddressBookRepository(JdbcClient db) {
        this.db = db;
    }

    public List<Person> byEmails(Scope scope, Collection<String> emails) {
        if (emails.isEmpty()) {
            return List.of();
        }
        return db.sql(SELECT + " and lower(k.email) in (:emails) order by c.name, k.id").param("team", scope.team())
                .param("leading", scope.leading()).param("viewer", scope.userId())
                .param("emails", emails.stream().map(e -> e.toLowerCase(Locale.ROOT)).distinct().toList()).query(Person.class).list();
    }

    public List<Person> search(Scope scope, String text, int limit) {
        String like = "%" + text.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return db.sql(SELECT + " and (lower(k.name) like :q escape '!' or lower(k.email) like :q escape '!' or lower(c.name) like :q escape '!')"
                        + " order by k.name, k.id limit :limit").param("team", scope.team())
                .param("leading", scope.leading()).param("viewer", scope.userId()).param("q", like).param("limit", limit)
                .query(Person.class).list();
    }
}
