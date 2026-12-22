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
import ru.eltex.producthub.crm.domain.CrmData.CompanyRef;
import ru.eltex.producthub.crm.domain.CrmData.Contact;
import ru.eltex.producthub.crm.domain.CrmData.Dictionaries;
import ru.eltex.producthub.crm.domain.CrmData.DictionaryKind;
import ru.eltex.producthub.crm.domain.CrmData.ExternalRef;
import ru.eltex.producthub.crm.domain.CrmData.Holding;
import ru.eltex.producthub.crm.domain.CrmData.LegalEntity;
import ru.eltex.producthub.crm.domain.CrmData.Manager;
import ru.eltex.producthub.crm.domain.CrmData.PersonOption;
import ru.eltex.producthub.crm.domain.CrmData.Profile;
import ru.eltex.producthub.crm.domain.CrmData.ProspectRow;
import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.CrmData.Site;
import ru.eltex.producthub.crm.domain.CrmData.SiteKind;
import ru.eltex.producthub.crm.domain.CrmForms;
import ru.eltex.producthub.crm.domain.CrmForms.CompanyForm;
import ru.eltex.producthub.crm.domain.CrmForms.ContactForm;
import ru.eltex.producthub.crm.domain.CrmForms.Filter;
import ru.eltex.producthub.crm.domain.CrmForms.FlagsForm;
import ru.eltex.producthub.crm.domain.CrmForms.LegalForm;
import ru.eltex.producthub.crm.domain.CrmForms.ProfileForm;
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
            rs.getString("name"), rs.getString("city"), rs.getString("address"), rs.getString("kpp"));
    private static final RowMapper<LegalEntity> LEGAL = (rs, row) -> new LegalEntity(rs.getLong("id"), rs.getLong("company_id"),
            rs.getString("name"), rs.getString("country"), rs.getString("identifier_type"), rs.getString("identifier_number"),
            rs.getString("address"), rs.getString("kpp"), rs.getString("ogrn"));
    private static final RowMapper<Assignment> ASSIGNMENT = (rs, row) -> new Assignment(rs.getLong("scope_id"),
            rs.getString("site_name"), rs.getString("direction"), rs.getLong("user_id"), rs.getString("full_name"), rs.getString("login"));
    private static final RowMapper<Manager> MANAGER = (rs, row) -> new Manager(rs.getLong("id"),
            rs.getString("full_name"), rs.getString("login"));
    private static final RowMapper<Contact> CONTACT = (rs, row) -> new Contact(rs.getLong("id"), rs.getString("name"),
            rs.getString("position"), rs.getString("email"), rs.getString("phone"), rs.getLong("version"), List.of(),
            (Long) rs.getObject("person_id"), rs.getString("prospect"), List.of());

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
                     and (lower(c.name) like :text escape '!' or c.inn like :text escape '!'
                          or lower(c.full_name) like :text escape '!' or lower(c.short_name) like :text escape '!'
                          or c.kpp = :number or c.ogrn = :number or exists (select 1 from crm_legal_entity e
                          where e.company_id = c.id and (lower(e.name) like :text escape '!' or e.identifier_number = :number)))
                    """);
            params.put("text", "%" + like(filter.q()) + "%");
            params.put("number", CrmForms.identifier(filter.q()));
            params.put("exact", filter.q().toLowerCase(Locale.ROOT));
            params.put("prefix", like(filter.q()) + "%");
        }
        switch (filter.status()) {
            case "archived" -> where.append(" and c.archived = true");
            case "blacklist" -> where.append(" and c.blacklisted = true");
            case "holding" -> where.append(" and (c.parent_id is not null or exists (select 1 from crm_company ch where ch.parent_id = c.id and ch.deleted = false)"
                    + " or exists (select 1 from crm_company_relation r where r.company_id = c.id or r.related_id = c.id))");
            default -> where.append(" and c.archived = false");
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

    /** Компании для общего поиска в шапке: название (любая часть) и ИНН (начало). Только видимые пользователю, без архива. */
    public Page<Company> searchForHub(Scope scope, String text, PageRequest page) {
        Map<String, Object> params = parameters(scope);
        String number = CrmForms.identifier(text);
        params.put("text", "%" + like(text) + "%");
        params.put("number", number);
        params.put("numberPrefix", like(number) + "%");
        String where = VISIBLE + """
                 and c.archived = false
                 and (lower(c.name) like :text escape '!' or c.inn like :numberPrefix escape '!'
                      or exists (select 1 from crm_legal_entity e where e.company_id = c.id and e.identifier_number = :number))
                """;
        long total = db.sql("select count(*) " + where).params(params).query(Long.class).single();
        if (page.getOffset() >= total) {
            return new PageImpl<>(List.of(), page, total);
        }
        List<Company> rows = db.sql("select " + COMPANY_COLUMNS + " " + where
                        + " order by case when c.inn = :number then 0 when lower(c.name) like :prefix escape '!' then 1 else 2 end,"
                        + " lower(c.name), c.id limit :limit offset :offset")
                .params(params).param("prefix", like(text) + "%")
                .param("limit", page.getPageSize()).param("offset", page.getOffset()).query(COMPANY).list();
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
                insert into crm_legal_entity (company_id, name, country, identifier_type, identifier_number, address, kpp, ogrn)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """, company, form.name(), form.country(), form.identifierType(), form.identifierNumber(), form.address(),
                form.kpp(), form.ogrn());
    }

    public List<Site> sites(long company) {
        return db.sql("select id, kind, name, city, address, kpp from crm_site where company_id = :company order by name, id")
                .param("company", company).query(SITE).list();
    }

    public long addSite(long company, SiteForm form) {
        return insert("""
                insert into crm_site (company_id, kind, name, city, address, kpp) values (?, ?, ?, ?, ?, ?)
                """, company, form.kind().name(), form.name(), form.city(), form.address(), form.kpp());
    }

    public List<Contact> contacts(Scope scope, long company) {
        List<Contact> people = db.sql("select * from crm_contact where company_id = :company order by name, id")
                .param("company", company).query(CONTACT).list();
        Map<Long, List<Site>> linked = new HashMap<>();
        db.sql("""
                select l.contact_id, s.id, s.kind, s.name, s.city, s.address, s.kpp
                from crm_contact_site l join crm_site s on s.id = l.site_id
                where l.company_id = :company order by s.name, s.id
                """).param("company", company).query(rs -> {
                    linked.computeIfAbsent(rs.getLong("contact_id"), key -> new ArrayList<>()).add(SITE.mapRow(rs, 0));
                });
        // Тот же человек в других компаниях, которые видит пользователь, одним запросом на всю карточку.
        Map<Long, List<CompanyRef>> others = new HashMap<>();
        if (scope != null) {
            Map<String, Object> params = parameters(scope);
            params.put("company", company);
            db.sql("""
                    select k.person_id, c.id, c.name from crm_contact k join crm_company c on c.id = k.company_id
                    where k.person_id in (select person_id from crm_contact where company_id = :company and person_id is not null)
                      and c.id <> :company and c.team_code = :team and c.deleted = false
                      and (:leading = true or exists (select 1 from crm_assignment a where a.company_id = c.id and a.user_id = :viewer))
                    order by c.name, c.id
                    """).params(params).query(rs -> {
                        others.computeIfAbsent(rs.getLong("person_id"), key -> new ArrayList<>())
                                .add(new CompanyRef(rs.getLong("id"), rs.getString("name")));
                    });
        }
        return people.stream().map(p -> new Contact(p.id(), p.name(), p.position(), p.email(), p.phone(), p.version(),
                linked.getOrDefault(p.id(), List.of()), p.personId(), p.prospect(),
                others.getOrDefault(p.personId() == null ? -1L : p.personId(), List.of()))).toList();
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

    // ---- реквизиты и признаки ----

    public Profile profile(long id) {
        return db.sql("""
                select full_name, short_name, kpp, ogrn, country, macroregion, locality, activity_type, price_level, work_terms,
                       blacklisted, blacklist_reason, archived, projects_forbidden, projects_forbidden_reason, version
                from crm_company where id = :id
                """).param("id", id).query((rs, row) -> new Profile(rs.getString("full_name"), rs.getString("short_name"),
                rs.getString("kpp"), rs.getString("ogrn"), rs.getString("country"), rs.getString("macroregion"),
                rs.getString("locality"), rs.getString("activity_type"), rs.getString("price_level"), rs.getString("work_terms"),
                rs.getBoolean("blacklisted"), rs.getString("blacklist_reason"), rs.getBoolean("archived"),
                rs.getBoolean("projects_forbidden"), rs.getString("projects_forbidden_reason"), rs.getLong("version"))).single();
    }

    public boolean updateProfile(long id, ProfileForm f) {
        return template.update("""
                update crm_company set full_name = ?, short_name = ?, kpp = ?, ogrn = ?, country = ?, macroregion = ?, locality = ?,
                       activity_type = ?, price_level = ?, work_terms = ?, version = version + 1
                where id = ? and version = ?
                """, f.fullName(), f.shortName(), f.kpp(), f.ogrn(), f.country(), f.macroregion(), f.locality(),
                f.activityType(), f.priceLevel(), f.workTerms(), id, f.version()) == 1;
    }

    public boolean updateFlags(long id, FlagsForm f) {
        return template.update("""
                update crm_company set blacklisted = ?, blacklist_reason = ?, archived = ?, projects_forbidden = ?,
                       projects_forbidden_reason = ?, version = version + 1
                where id = ? and version = ?
                """, f.blacklisted(), f.blacklistReason(), f.archived(), f.projectsForbidden(), f.projectsForbiddenReason(),
                id, f.version()) == 1;
    }

    public boolean projectsForbidden(long id) {
        return Boolean.TRUE.equals(db.sql("select projects_forbidden from crm_company where id = :id").param("id", id)
                .query(Boolean.class).optional().orElse(false));
    }

    /** Другая компания команды с тем же ОГРН или с тем же ИНН и КПП (id, даже если пользователь ее не видит). */
    public Optional<Long> sameRequisites(String team, String inn, String kpp, String ogrn, long excluding) {
        return db.sql("""
                        select c.id from crm_company c where c.team_code = :team and c.deleted = false and c.id <> :excluding
                          and ((:ogrn <> '' and c.ogrn = :ogrn) or (:kpp <> '' and :inn <> '' and c.inn = :inn and c.kpp = :kpp))
                        order by c.id limit 1
                        """).param("team", team).param("inn", inn).param("kpp", kpp).param("ogrn", ogrn)
                .param("excluding", excluding).query(Long.class).optional();
    }

    public List<ExternalRef> externalRefs(String entityType, long entityId) {
        return db.sql("""
                select system, external_id, external_key from external_ref where entity_type = :type and entity_id = :id
                order by system, external_id
                """).param("type", entityType).param("id", entityId)
                .query((rs, row) -> new ExternalRef(rs.getString("system"), rs.getString("external_id"), rs.getString("external_key")))
                .list();
    }

    // ---- холдинги ----

    public Holding holding(Scope scope, long id) {
        Map<String, Object> params = parameters(scope);
        params.put("id", id);
        CompanyRef parent = db.sql("select p.id, p.name " + VISIBLE.replace("from crm_company c", "from crm_company c join crm_company p on p.id = c.parent_id")
                        .replace("where c.team_code", "where p.deleted = false and c.id = :id and c.team_code"))
                .params(params).query((rs, row) -> new CompanyRef(rs.getLong("id"), rs.getString("name"))).optional().orElse(null);
        List<CompanyRef> children = db.sql("select " + "c.id, c.name " + VISIBLE + " and c.parent_id = :id order by c.name, c.id")
                .params(params).query((rs, row) -> new CompanyRef(rs.getLong("id"), rs.getString("name"))).list();
        List<CompanyRef> related = db.sql("select c.id, c.name " + VISIBLE
                        + " and c.id in (select related_id from crm_company_relation where company_id = :id"
                        + " union select company_id from crm_company_relation where related_id = :id) order by c.name, c.id")
                .params(params).query((rs, row) -> new CompanyRef(rs.getLong("id"), rs.getString("name"))).list();
        return new Holding(parent, children, related);
    }

    /** Родитель компании, даже если пользователь его не видит (для проверки циклов). */
    public Optional<Long> parentOf(long id) {
        return db.sql("select parent_id from crm_company where id = :id and parent_id is not null").param("id", id)
                .query(Long.class).optional();
    }

    public void setParent(long id, Long parent) {
        template.update("update crm_company set parent_id = ? where id = ?", parent, id);
    }

    public void addRelation(long a, long b) {
        template.update("insert into crm_company_relation (company_id, related_id) values (?, ?)", Math.min(a, b), Math.max(a, b));
    }

    public boolean removeRelation(long a, long b) {
        return template.update("delete from crm_company_relation where company_id = ? and related_id = ?",
                Math.min(a, b), Math.max(a, b)) == 1;
    }

    public boolean relationExists(long a, long b) {
        return Boolean.TRUE.equals(template.queryForObject("select count(*) > 0 from crm_company_relation where company_id = ? and related_id = ?",
                Boolean.class, Math.min(a, b), Math.max(a, b)));
    }

    /** Компании команды, которые можно выбрать как связанные или головные: видимые, живые, кроме самой компании. */
    public List<CompanyRef> otherCompanies(Scope scope, long excluding) {
        Map<String, Object> params = parameters(scope);
        params.put("excluding", excluding);
        return db.sql("select c.id, c.name " + VISIBLE + " and c.id <> :excluding order by lower(c.name), c.id")
                .params(params).query((rs, row) -> new CompanyRef(rs.getLong("id"), rs.getString("name"))).list();
    }

    // ---- слияние ----

    public Optional<Long> mergedInto(long id) {
        return db.sql("select merged_into_id from crm_company where id = :id and deleted = true and merged_into_id is not null")
                .param("id", id).query(Long.class).optional();
    }

    /**
     * Переносит все данные компании-дубля в целевую. Площадки и контакты с составными ключами переносятся
     * копированием и переключением ссылок, чтобы не нарушать внешние ключи сделок и назначений.
     */
    public void mergeInto(long source, long target) {
        // Площадки: копия в целевой компании, сделки и привязки контактов переключаются на копию.
        Map<Long, Long> siteMap = new HashMap<>();
        for (Site site : sites(source)) {
            long copy = insert("insert into crm_site (company_id, kind, name, city, address, kpp) values (?, ?, ?, ?, ?, ?)",
                    target, site.kind().name(), site.name(), site.city(), site.address(), site.kpp());
            siteMap.put(site.id(), copy);
        }
        siteMap.forEach((from, to) -> template.update("update crm_deal set company_id = ?, site_id = ? where company_id = ? and site_id = ?",
                target, to, source, from));
        template.update("update crm_deal set company_id = ? where company_id = ?", target, source);
        template.update("update crm_deal set partner_company_id = ? where partner_company_id = ?", target, source);
        template.update("""
                insert into crm_company_marketing (company_id, event_id) select cast(? as bigint), m.event_id from crm_company_marketing m
                where m.company_id = ? and m.event_id not in (select t.event_id from crm_company_marketing t where t.company_id = ?)
                """, target, source, target);
        template.update("delete from crm_company_marketing where company_id = ?", source);

        // Контакты: связи с площадками снимаются, контакт переезжает, связи ставятся на копии площадок.
        List<long[]> links = template.query("select contact_id, site_id from crm_contact_site where company_id = ?",
                (rs, row) -> new long[]{rs.getLong(1), rs.getLong(2)}, source);
        template.update("delete from crm_contact_site where company_id = ?", source);
        template.update("update crm_contact set company_id = ? where company_id = ?", target, source);
        for (long[] link : links) {
            Long to = siteMap.get(link[1]);
            if (to != null) {
                template.update("insert into crm_contact_site (company_id, contact_id, site_id) values (?, ?, ?)", target, link[0], to);
            }
        }

        // Ответственные: общие направления цели имеют приоритет, остальные переносятся.
        List<Object[]> assignments = template.query("select scope_id, site_id, direction, user_id from crm_assignment where company_id = ?",
                (rs, row) -> new Object[]{rs.getLong(1), rs.getObject(2), rs.getString(3), rs.getLong(4)}, source);
        template.update("delete from crm_assignment where company_id = ?", source);
        for (Object[] a : assignments) {
            long scopeId = (Long) a[0];
            Long newSite = a[1] == null ? null : siteMap.get(((Number) a[1]).longValue());
            if (scopeId != 0 && newSite == null) {
                continue;
            }
            long newScope = scopeId == 0 ? 0 : newSite;
            boolean exists = Boolean.TRUE.equals(template.queryForObject(
                    "select count(*) > 0 from crm_assignment where company_id = ? and scope_id = ? and direction = ?",
                    Boolean.class, target, newScope, a[2]));
            if (!exists) {
                template.update("insert into crm_assignment (company_id, scope_id, site_id, direction, user_id) values (?, ?, ?, ?, ?)",
                        target, newScope, newScope == 0 ? null : newScope, a[2], a[3]);
            }
        }

        template.update("update crm_legal_entity set company_id = ? where company_id = ?", target, source);

        // Схемы: переносятся, только если у цели такой схемы еще нет; ссылки на площадки переписываются на копии.
        List<Object[]> maps = template.query("select map_kind, context_key, diagram_json, version from crm_company_map where company_id = ?",
                (rs, row) -> new Object[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4)}, source);
        for (Object[] m : maps) {
            String key = (String) m[1];
            String json = (String) m[2];
            for (var entry : siteMap.entrySet()) {
                json = json.replace("site:" + entry.getKey() + "\"", "site:" + entry.getValue() + "\"");
                if (key.equals("site:" + entry.getKey())) {
                    key = "site:" + entry.getValue();
                }
            }
            boolean exists = Boolean.TRUE.equals(template.queryForObject(
                    "select count(*) > 0 from crm_company_map where company_id = ? and map_kind = ? and context_key = ?",
                    Boolean.class, target, m[0], key));
            if (!exists) {
                template.update("insert into crm_company_map (company_id, map_kind, context_key, diagram_json, version) values (?, ?, ?, ?, ?)",
                        target, m[0], key, json, m[3]);
            }
        }

        // Холдинг: дочерние дубля переходят к цели, связи переносятся без самосвязей и повторов.
        template.update("update crm_company set parent_id = ? where parent_id = ? and id <> ?", target, source, target);
        template.update("update crm_company set parent_id = null where id = ? and parent_id = ?", target, source);
        template.update("update crm_company set parent_id = null where id = ?", source);
        List<Long> related = template.queryForList("""
                select related_id from crm_company_relation where company_id = ?
                union select company_id from crm_company_relation where related_id = ?
                """, Long.class, source, source);
        template.update("delete from crm_company_relation where company_id = ? or related_id = ?", source, source);
        for (long other : related) {
            if (other != target && !relationExists(other, target)) {
                addRelation(other, target);
            }
        }

        // Внешние идентификаторы теперь ведут на целевую компанию.
        template.update("update external_ref set entity_id = ? where entity_type = 'COMPANY' and entity_id = ?", target, source);

        // Пустые реквизиты цели дополняются из дубля, признаки ограничений объединяются.
        template.update("""
                update crm_company set
                  inn = case when inn = '' then (select s.inn from crm_company s where s.id = ?) else inn end,
                  full_name = case when full_name = '' then (select s.full_name from crm_company s where s.id = ?) else full_name end,
                  short_name = case when short_name = '' then (select s.short_name from crm_company s where s.id = ?) else short_name end,
                  kpp = case when kpp = '' then (select s.kpp from crm_company s where s.id = ?) else kpp end,
                  ogrn = case when ogrn = '' then (select s.ogrn from crm_company s where s.id = ?) else ogrn end,
                  country = case when country = '' then (select s.country from crm_company s where s.id = ?) else country end,
                  macroregion = case when macroregion = '' then (select s.macroregion from crm_company s where s.id = ?) else macroregion end,
                  locality = case when locality = '' then (select s.locality from crm_company s where s.id = ?) else locality end,
                  activity_type = case when activity_type = '' then (select s.activity_type from crm_company s where s.id = ?) else activity_type end,
                  price_level = case when price_level = '' then (select s.price_level from crm_company s where s.id = ?) else price_level end,
                  work_terms = case when work_terms = '' then (select s.work_terms from crm_company s where s.id = ?) else work_terms end,
                  blacklisted = blacklisted or (select s.blacklisted from crm_company s where s.id = ?),
                  blacklist_reason = case when blacklist_reason = '' then (select s.blacklist_reason from crm_company s where s.id = ?) else blacklist_reason end,
                  projects_forbidden = projects_forbidden or (select s.projects_forbidden from crm_company s where s.id = ?),
                  projects_forbidden_reason = case when projects_forbidden_reason = '' then (select s.projects_forbidden_reason from crm_company s where s.id = ?) else projects_forbidden_reason end,
                  version = version + 1
                where id = ?
                """, source, source, source, source, source, source, source, source, source, source, source, source,
                source, source, source, target);

        template.update("update crm_company set deleted = true, merged_into_id = ?, version = version + 1 where id = ?", target, source);
    }

    /** Сделки, в которых компания - заказчик или партнер. */
    public List<Long> dealIds(long company) {
        return template.queryForList("select id from crm_deal where deleted = false and (company_id = ? or partner_company_id = ?)",
                Long.class, company, company);
    }

    // ---- люди и перспективность ----

    public long addPerson(String team, String name) {
        return insert("insert into crm_person (team_code, name) values (?, ?)", team, name);
    }

    public boolean personInTeam(String team, long personId) {
        return Boolean.TRUE.equals(template.queryForObject("select count(*) > 0 from crm_person where id = ? and team_code = ?",
                Boolean.class, personId, team));
    }

    public void setContactPerson(long company, long contact, long person) {
        template.update("update crm_contact set person_id = ? where company_id = ? and id = ?", person, company, contact);
    }

    public void setProspect(long company, long contact, String prospect) {
        template.update("update crm_contact set prospect = ?, prospect_changed_at = ? where company_id = ? and id = ?",
                prospect, prospect.isEmpty() ? null : java.sql.Timestamp.valueOf(java.time.LocalDateTime.now()), company, contact);
    }

    /** Люди из других компаний, которых видит пользователь, для выбора «это тот же человек». */
    public List<PersonOption> peopleElsewhere(Scope scope, long excludingCompany) {
        Map<String, Object> params = parameters(scope);
        params.put("excluding", excludingCompany);
        return db.sql("select k.person_id, k.name, c.name company_name from crm_contact k join crm_company c on c.id = k.company_id "
                        + "where c.team_code = :team and c.deleted = false and c.id <> :excluding and k.person_id is not null "
                        + "and (:leading = true or exists (select 1 from crm_assignment a where a.company_id = c.id and a.user_id = :viewer)) "
                        + "order by lower(k.name), k.id limit 500")
                .params(params).query((rs, row) -> new PersonOption(rs.getLong("person_id"), rs.getString("name") + " - " + rs.getString("company_name"))).list();
    }

    public List<ProspectRow> prospects(Scope scope, String level) {
        Map<String, Object> params = parameters(scope);
        params.put("level", level);
        return db.sql("select k.id, c.id company_id, c.name company_name, k.name, k.position, k.prospect, k.prospect_changed_at "
                        + VISIBLE.replace("from crm_company c where", "from crm_company c join crm_contact k on k.company_id = c.id where")
                        + " and k.prospect <> '' and (:level = '' or k.prospect = :level) order by k.prospect_changed_at desc, k.id")
                .params(params).query((rs, row) -> new ProspectRow(rs.getLong("id"), rs.getLong("company_id"), rs.getString("company_name"),
                        rs.getString("name"), rs.getString("position"), rs.getString("prospect"),
                        rs.getTimestamp("prospect_changed_at") == null ? null : rs.getTimestamp("prospect_changed_at").toLocalDateTime())).list();
    }

    public Optional<String> prospectOf(long company, long contact) {
        return db.sql("select prospect from crm_contact where company_id = :c and id = :id").param("c", company).param("id", contact)
                .query(String.class).optional();
    }

    private long insert(String sql, Object... values) {
        var key = new GeneratedKeyHolder();
        db.sql(sql).params(values).update(key, "id");
        return key.getKey().longValue();
    }
}
