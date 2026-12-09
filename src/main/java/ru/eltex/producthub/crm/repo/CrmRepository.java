package ru.eltex.producthub.crm.repo;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.crm.domain.CrmData.Assignment;
import ru.eltex.producthub.crm.domain.CrmData.Company;
import ru.eltex.producthub.crm.domain.CrmData.Contact;
import ru.eltex.producthub.crm.domain.CrmData.Dictionaries;
import ru.eltex.producthub.crm.domain.CrmData.DictionaryKind;
import ru.eltex.producthub.crm.domain.CrmData.LegalEntity;
import ru.eltex.producthub.crm.domain.CrmData.Manager;
import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.CrmData.Site;
import ru.eltex.producthub.crm.domain.CrmData.SiteKind;
import ru.eltex.producthub.crm.domain.CrmForms;
import ru.eltex.producthub.crm.domain.CrmForms.CompanyForm;
import ru.eltex.producthub.crm.domain.CrmForms.ContactForm;
import ru.eltex.producthub.crm.domain.CrmForms.Filter;
import ru.eltex.producthub.crm.domain.CrmForms.LegalForm;
import ru.eltex.producthub.crm.domain.CrmForms.SiteForm;

@Repository
public class CrmRepository {

    private static final String COMPANY_COLUMNS = "c.id, c.name, c.inn, c.category, c.region, c.industry, c.channel, c.version";
    private static final String VISIBLE = """
            from crm_company c where c.team_code = :team and c.deleted = false
              and (:leading = true or exists (select 1 from crm_assignment a where a.company_id = c.id and a.user_id = :viewer))
            """;
    private static final String MANAGERS = """
            select u.id, u.full_name, u.login from crm_member m join app_user u on u.id = m.user_id
            where m.team_code = :team and m.is_lead = false and u.active = true
              and exists (select 1 from app_user_role r where r.user_id = u.id and r.role = 'SALES')
            """;
    private static final String ASSIGNMENTS = """
            select a.scope_id, s.name site_name, a.direction, u.id user_id, u.full_name, u.login
            from crm_assignment a join app_user u on u.id = a.user_id left join crm_site s on s.id = a.site_id
            where a.company_id = :company
            """;
    private static final RowMapper<Company> COMPANY = (rs, row) -> new Company(rs.getLong("id"), rs.getString("name"),
            rs.getString("inn"), rs.getString("category"), rs.getString("region"), rs.getString("industry"), rs.getString("channel"), rs.getLong("version"));
    private static final RowMapper<Site> SITE = (rs, row) -> new Site(rs.getLong("id"), SiteKind.valueOf(rs.getString("kind")),
            rs.getString("name"), rs.getString("city"), rs.getString("address"));
    private static final RowMapper<LegalEntity> LEGAL = (rs, row) -> new LegalEntity(rs.getLong("id"), rs.getLong("company_id"),
            rs.getString("name"), rs.getString("country"), rs.getString("identifier_type"), rs.getString("identifier_number"),
            rs.getString("address"));
    private static final RowMapper<Assignment> ASSIGNMENT = (rs, row) -> new Assignment(rs.getLong("scope_id"),
            rs.getString("site_name"), rs.getString("direction"), rs.getLong("user_id"), rs.getString("full_name"), rs.getString("login"));
    private static final RowMapper<Manager> MANAGER = (rs, row) -> new Manager(rs.getLong("id"),
            rs.getString("full_name"), rs.getString("login"));
    private static final RowMapper<Contact> CONTACT = (rs, row) -> new Contact(rs.getLong("id"), rs.getString("name"),
            rs.getString("position"), rs.getString("email"), rs.getString("phone"), rs.getLong("version"), List.of());

    private final JdbcClient db;
    private final JdbcTemplate template;

    public CrmRepository(JdbcClient db, JdbcTemplate template) {
        this.db = db;
        this.template = template;
    }

    public Optional<Scope> scope(long userId) {
        return db.sql("""
                        select m.team_code, m.is_lead from crm_member m join app_user u on u.id = m.user_id
                        where u.id = :user and u.active = true
                        """).param("user", userId)
                .query((rs, row) -> new Scope(userId, rs.getString("team_code"), rs.getBoolean("is_lead"))).optional();
    }

    /**
     * Включает пользователя в команду CRM, если он еще ни в одной команде не состоит, или выравнивает признак руководителя
     * по текущим ролям. Нужен для входа через LDAP: роли приходят из групп каталога, а отдельного списка участников нет.
     */
    public void ensureMember(long userId, String team, boolean leading) {
        if (Boolean.FALSE.equals(template.queryForObject("select count(*) > 0 from crm_team where code = ?", Boolean.class, team))) {
            template.update("insert into crm_team (code) values (?)", team);
        }
        if (Boolean.TRUE.equals(template.queryForObject("select count(*) > 0 from crm_member where user_id = ?", Boolean.class, userId))) {
            template.update("update crm_member set is_lead = ? where user_id = ?", leading, userId);
        } else {
            template.update("insert into crm_member (user_id, team_code, is_lead) values (?, ?, ?)", userId, team, leading);
        }
    }

    public Page<Company> list(Scope scope, Filter filter, PageRequest page, boolean descending) {
        Map<String, Object> params = parameters(scope);
        StringBuilder where = new StringBuilder(VISIBLE);
        if (!filter.q().isEmpty()) {
            where.append("""
                     and (lower(c.name) like :text escape '!' or c.inn like :text escape '!' or exists (select 1 from crm_legal_entity e
                          where e.company_id = c.id and (lower(e.name) like :text escape '!' or e.identifier_number = :number)))
                    """);
            params.put("text", "%" + like(filter.q()) + "%");
            params.put("number", CrmForms.identifier(filter.q()));
            params.put("exact", filter.q().toLowerCase(Locale.ROOT));
            params.put("prefix", like(filter.q()) + "%");
        }
        exactFilter(where, params, "category", filter.category());
        exactFilter(where, params, "region", filter.region());
        exactFilter(where, params, "industry", filter.industry());
        exactFilter(where, params, "channel", filter.channel());
        if (filter.owner() != null) {
            where.append(" and exists (select 1 from crm_assignment a where a.company_id = c.id and a.user_id = :owner)");
            params.put("owner", filter.owner());
        }
        long total = db.sql("select count(*) " + where).params(params).query(Long.class).single();
        if (page.getOffset() >= total) {
            return new PageImpl<>(List.of(), page, total);
        }
        // При поиске сначала точное совпадение ИНН компании, затем ИНН/реквизит юрлица, затем название целиком
        // и начало названия. Внутри каждой группы - обычная сортировка по названию.
        String relevance = filter.q().isEmpty() ? "" : """
                case when c.inn = :number then 0
                     when exists (select 1 from crm_legal_entity e where e.company_id = c.id and e.identifier_number = :number) then 1
                     when lower(c.name) = :exact then 2
                     when lower(c.name) like :prefix escape '!' then 3 else 4 end,
                """;
        List<Company> rows = db.sql("select " + COMPANY_COLUMNS + " " + where + " order by " + relevance
                        + (descending ? " lower(c.name) desc, c.id desc" : " lower(c.name), c.id")
                        + " limit :limit offset :offset")
                .params(params).param("limit", page.getPageSize()).param("offset", page.getOffset())
                .query(COMPANY).list();
        return new PageImpl<>(rows, page, total);
    }

    private static String like(String text) {
        return text.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static void exactFilter(StringBuilder where, Map<String, Object> params, String column, String value) {
        if (!value.isEmpty()) {
            where.append(" and lower(c.").append(column).append(") = :").append(column);
            params.put(column, value.toLowerCase(Locale.ROOT));
        }
    }

    public Optional<Company> company(Scope scope, long id) {
        return db.sql("select " + COMPANY_COLUMNS + " " + VISIBLE + " and c.id = :id")
                .params(parameters(scope)).param("id", id).query(COMPANY).optional();
    }

    public void lock(long companyId) {
        db.sql("select id from crm_company where id = :id for update").param("id", companyId).query(Long.class).single();
    }

    public Optional<Company> sameName(Scope scope, String name, long excluding) {
        return db.sql("select " + COMPANY_COLUMNS + " " + VISIBLE
                        + " and lower(c.name) = :name and c.id <> :excluding order by c.id limit 1")
                .params(parameters(scope)).param("name", name.toLowerCase(Locale.ROOT)).param("excluding", excluding)
                .query(COMPANY).optional();
    }

    /**
     * Ищет другую компанию команды с тем же ИНН: в поле компании или среди реквизитов ИНН ее юрлиц.
     * Возвращает id найденной компании, даже если текущий пользователь ее не видит.
     */
    public Optional<Long> sameInn(String team, String inn, long excluding) {
        return db.sql("""
                        select c.id from crm_company c where c.team_code = :team and c.deleted = false and c.id <> :excluding
                          and (c.inn = :inn or exists (select 1 from crm_legal_entity e where e.company_id = c.id
                               and e.country = 'RU' and e.identifier_type = 'ИНН' and e.identifier_number = :inn))
                        order by c.id limit 1
                        """).param("team", team).param("inn", inn).param("excluding", excluding)
                .query(Long.class).optional();
    }

    public Dictionaries dictionaries(String team) {
        Map<DictionaryKind, List<String>> values = new EnumMap<>(DictionaryKind.class);
        for (DictionaryKind kind : DictionaryKind.values()) {
            values.put(kind, new ArrayList<>());
        }
        db.sql("select kind, label from crm_dictionary where team_code = :team order by value_key")
                .param("team", team)
                .query(rs -> {
                    values.get(DictionaryKind.valueOf(rs.getString("kind"))).add(rs.getString("label"));
                });
        return new Dictionaries(values.get(DictionaryKind.CATEGORY), values.get(DictionaryKind.REGION),
                values.get(DictionaryKind.INDUSTRY), values.get(DictionaryKind.CHANNEL));
    }

    /** Значение справочника в том написании, в каком оно хранится, без учета регистра. */
    public Optional<String> dictionaryValue(String team, DictionaryKind kind, String value) {
        return db.sql("select label from crm_dictionary where team_code = :team and kind = :kind and value_key = :key")
                .param("team", team).param("kind", kind.name()).param("key", value.toLowerCase(Locale.ROOT))
                .query(String.class).optional();
    }

    public void addDictionaryValue(String team, DictionaryKind kind, String value) {
        template.update("insert into crm_dictionary (team_code, kind, value_key, label) values (?, ?, ?, ?)",
                team, kind.name(), value.toLowerCase(Locale.ROOT), value);
    }

    private static Map<String, Object> parameters(Scope scope) {
        return new HashMap<>(Map.of("team", scope.team(), "leading", scope.leading(), "viewer", scope.userId()));
    }

    public long addCompany(String team, CompanyForm form) {
        return insert("""
                insert into crm_company (team_code, name, inn, category, region, industry, channel) values (?, ?, ?, ?, ?, ?, ?)
                """, team, form.name(), form.inn(), form.category(), form.region(), form.industry(), form.channel());
    }

    public boolean updateCompany(long id, CompanyForm form) {
        return template.update("""
                update crm_company set name = ?, inn = ?, category = ?, region = ?, industry = ?, channel = ?, version = version + 1
                where id = ? and version = ?
                """, form.name(), form.inn(), form.category(), form.region(), form.industry(), form.channel(), id,
                form.version()) == 1;
    }

    public List<LegalEntity> legalEntities(long company) {
        return db.sql("select * from crm_legal_entity where company_id = :company order by name, id")
                .param("company", company).query(LEGAL).list();
    }

    public Optional<LegalEntity> legalDuplicate(LegalForm form) {
        return db.sql("""
                        select * from crm_legal_entity where country = :country and identifier_type = :type and identifier_number = :number
                        """).param("country", form.country()).param("type", form.identifierType()).param("number", form.identifierNumber())
                .query(LEGAL).optional();
    }

    public void addLegal(long company, LegalForm form) {
        template.update("""
                insert into crm_legal_entity (company_id, name, country, identifier_type, identifier_number, address)
                values (?, ?, ?, ?, ?, ?)
                """, company, form.name(), form.country(), form.identifierType(), form.identifierNumber(), form.address());
    }

    public List<Site> sites(long company) {
        return db.sql("select id, kind, name, city, address from crm_site where company_id = :company order by name, id")
                .param("company", company).query(SITE).list();
    }

    public long addSite(long company, SiteForm form) {
        return insert("""
                insert into crm_site (company_id, kind, name, city, address) values (?, ?, ?, ?, ?)
                """, company, form.kind().name(), form.name(), form.city(), form.address());
    }

    public List<Contact> contacts(long company) {
        List<Contact> people = db.sql("select * from crm_contact where company_id = :company order by name, id")
                .param("company", company).query(CONTACT).list();
        Map<Long, List<Site>> linked = new HashMap<>();
        db.sql("""
                select l.contact_id, s.id, s.kind, s.name, s.city, s.address
                from crm_contact_site l join crm_site s on s.id = l.site_id
                where l.company_id = :company order by s.name, s.id
                """).param("company", company).query(rs -> {
                    linked.computeIfAbsent(rs.getLong("contact_id"), key -> new ArrayList<>()).add(SITE.mapRow(rs, 0));
                });
        return people.stream().map(p -> new Contact(p.id(), p.name(), p.position(), p.email(), p.phone(), p.version(),
                linked.getOrDefault(p.id(), List.of()))).toList();
    }

    public Optional<Contact> contact(long company, long id) {
        return db.sql("select * from crm_contact where company_id = :company and id = :id")
                .param("company", company).param("id", id).query(CONTACT).optional();
    }

    public List<Long> contactSiteIds(long company, long id) {
        return db.sql("select site_id from crm_contact_site where company_id = :company and contact_id = :id order by site_id")
                .param("company", company).param("id", id).query(Long.class).list();
    }

    public long addContact(long company, ContactForm form) {
        return insert("""
                insert into crm_contact (company_id, name, position, email, phone) values (?, ?, ?, ?, ?)
                """, company, form.name(), form.position(), form.email(), form.phone());
    }

    public boolean updateContact(long company, long id, ContactForm form) {
        return template.update("""
                update crm_contact set name = ?, position = ?, email = ?, phone = ?, version = version + 1
                where company_id = ? and id = ? and version = ?
                """, form.name(), form.position(), form.email(), form.phone(), company, id, form.version()) == 1;
    }

    public void replaceContactSites(long company, long contact, List<Long> siteIds) {
        template.update("delete from crm_contact_site where company_id = ? and contact_id = ?", company, contact);
        if (!siteIds.isEmpty()) {
            template.batchUpdate("insert into crm_contact_site (company_id, contact_id, site_id) values (?, ?, ?)",
                    siteIds.stream().map(id -> new Object[]{company, contact, id}).toList());
        }
    }

    public List<Manager> managers(String team) {
        return db.sql(MANAGERS + " order by u.full_name, u.id").param("team", team).query(MANAGER).list();
    }

    public Optional<Manager> manager(String team, long id) {
        return db.sql(MANAGERS + " and u.id = :id").param("team", team).param("id", id).query(MANAGER).optional();
    }

    public List<Assignment> assignments(long company) {
        return db.sql(ASSIGNMENTS + " order by a.scope_id, a.direction")
                .param("company", company).query(ASSIGNMENT).list();
    }

    public Optional<Assignment> assignment(long company, long scopeId, String direction) {
        return db.sql(ASSIGNMENTS + " and a.scope_id = :scope and a.direction = :direction")
                .param("company", company).param("scope", scopeId).param("direction", direction).query(ASSIGNMENT).optional();
    }

    public void addAssignment(long company, long scopeId, String direction, long manager) {
        template.update("insert into crm_assignment (company_id, scope_id, site_id, direction, user_id) values (?, ?, ?, ?, ?)",
                company, scopeId, scopeId == 0 ? null : scopeId, direction, manager);
    }

    public void changeAssignment(long company, long scopeId, String direction, long manager) {
        template.update("update crm_assignment set user_id = ? where company_id = ? and scope_id = ? and direction = ?",
                manager, company, scopeId, direction);
    }

    private long insert(String sql, Object... values) {
        var key = new GeneratedKeyHolder();
        db.sql(sql).params(values).update(key, "id");
        return key.getKey().longValue();
    }
}
