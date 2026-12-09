package ru.eltex.producthub.crm.repo;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Запросы CRM для уведомлений и подписок: название объекта, ответственные, видимость для произвольного пользователя. */
@Repository
public class CrmNotificationRepository {

    private final JdbcClient db;

    public CrmNotificationRepository(JdbcClient db) {
        this.db = db;
    }

    public Optional<String> dealName(long id) {
        return db.sql("""
                        select d.name from crm_deal d join crm_company c on c.id = d.company_id
                        where d.id = :id and d.deleted = false and c.deleted = false
                        """).param("id", id).query(String.class).optional();
    }

    public Optional<String> companyName(long id) {
        return db.sql("select name from crm_company where id = :id and deleted = false").param("id", id)
                .query(String.class).optional();
    }

    /** Ответственный и команда сделки. */
    public Set<Long> dealPeople(long id) {
        Set<Long> people = new HashSet<>(db.sql("select owner_id from crm_deal where id = :id").param("id", id)
                .query(Long.class).list());
        people.addAll(db.sql("select user_id from crm_deal_team where deal_id = :id").param("id", id).query(Long.class).list());
        return people;
    }

    /** Ответственные менеджеры компании (по направлениям и площадкам). */
    public Set<Long> companyPeople(long id) {
        return db.sql("select distinct user_id from crm_assignment where company_id = :id").param("id", id)
                .query(Long.class).set();
    }
}
