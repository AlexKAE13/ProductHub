package ru.eltex.producthub.crm.repo;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.crm.domain.DealData.Comment;
import ru.eltex.producthub.crm.domain.DealData.CommentFile;
import ru.eltex.producthub.crm.domain.DealData.Item;
import ru.eltex.producthub.crm.domain.DealData.MarketingEvent;
import ru.eltex.producthub.crm.domain.DealData.Option;
import ru.eltex.producthub.crm.domain.DealData.PortalStatus;
import ru.eltex.producthub.crm.domain.DealData.SavedView;
import ru.eltex.producthub.crm.domain.DealData.State;
import ru.eltex.producthub.crm.domain.DealData.UnmappedStatus;

/** Данные вокруг сделки: спецификация, комментарии, справочники, статусы портала, мероприятия, сохраненные виды. */
@Repository
public class DealExtrasRepository {

    public enum Kind { TEAM_ROLE, PRICE_TYPE }

    /** К чему привязывают мероприятие. */
    public enum MarketingTarget {
        DEAL("crm_deal_marketing", "deal_id"), COMPANY("crm_company_marketing", "company_id");

        private final String table;
        private final String column;

        MarketingTarget(String table, String column) {
            this.table = table;
            this.column = column;
        }
    }

    public record DictionaryItem(long id, String name, boolean active) {
    }

    private static final String ITEMS = """
            select i.id, i.deal_id, i.article, i.quantity, i.note, s.model, s.name_ru sku_name from crm_deal_item i
            left join sku s on s.deleted = false and s.id = coalesce(i.sku_id,
                (select m.id from sku m where m.model_normalized = i.article_normalized))
            """;

    private final JdbcClient db;
    private final JdbcTemplate sql;

    public DealExtrasRepository(JdbcClient db, JdbcTemplate sql) {
        this.db = db;
        this.sql = sql;
    }

    // ---- спецификация ----

    public List<Item> items(Collection<Long> deals) {
        return deals.isEmpty() ? List.of() : db.sql(ITEMS + " where i.deal_id in (:deals) order by i.deal_id, i.id")
                .param("deals", deals).query(Item.class).list();
    }

    public Optional<Item> item(long deal, long id) {
        return db.sql(ITEMS + " where i.deal_id = :deal and i.id = :id").param("deal", deal).param("id", id)
                .query(Item.class).optional();
    }

    public Optional<Long> itemByArticle(long deal, String normalized) {
        return db.sql("select min(id) from crm_deal_item where deal_id = :deal and article_normalized = :article")
                .param("deal", deal).param("article", normalized).query(Long.class).optional();
    }

    public void addItem(long deal, String article, String normalized, int quantity, String note) {
        sql.update("""
                insert into crm_deal_item (deal_id, article, article_normalized, sku_id, quantity, note)
                values (?, ?, ?, (select id from sku where model_normalized = ? and deleted = false), ?, ?)
                """, deal, article, normalized, normalized, quantity, note);
    }

    public void editItem(long id, int quantity, String note) {
        sql.update("update crm_deal_item set quantity = ?, note = ? where id = ?", quantity, note, id);
    }

    public void removeItem(long id) {
        sql.update("delete from crm_deal_item where id = ?", id);
    }

    // ---- комментарии ----

    public List<Comment> comments(long deal) {
        Map<Long, List<CommentFile>> files = db.sql("""
                        select f.id, f.comment_id, f.file_name, f.storage_key, f.file_size from crm_deal_comment_file f
                        join crm_deal_comment c on c.id = f.comment_id where c.deal_id = :deal and c.deleted = false order by f.id
                        """).param("deal", deal).query(CommentFile.class).list().stream()
                .collect(java.util.stream.Collectors.groupingBy(CommentFile::commentId));
        return db.sql("select id, event_id, author_id, body, edited_at, deleted from crm_deal_comment where deal_id = :deal order by id")
                .param("deal", deal)
                .query((rs, row) -> new Comment(rs.getLong("id"), rs.getLong("event_id"), rs.getLong("author_id"),
                        rs.getString("body"), rs.getObject("edited_at", java.time.LocalDateTime.class), rs.getBoolean("deleted"),
                        files.getOrDefault(rs.getLong("id"), List.of()))).list();
    }

    public long addComment(long deal, long event, long author, String body) {
        return insert("insert into crm_deal_comment (deal_id, event_id, author_id, body) values (?, ?, ?, ?)", deal, event, author, body);
    }

    public void editComment(long id, String body, long event, String excerpt) {
        sql.update("update crm_deal_comment set body = ?, edited_at = current_timestamp where id = ?", body, id);
        sql.update("update crm_deal_event set details = ? where id = ?", excerpt, event);
    }

    /** Текст стирается, в ленте остается отметка об удалении. */
    public void removeComment(long id, long event) {
        sql.update("update crm_deal_comment set body = '', deleted = true where id = ?", id);
        sql.update("update crm_deal_event set details = '' where id = ?", event);
        sql.update("delete from crm_deal_comment_file where comment_id = ?", id);
    }

    public void addFile(long comment, String name, String key, long size) {
        sql.update("insert into crm_deal_comment_file (comment_id, file_name, storage_key, file_size) values (?, ?, ?, ?)",
                comment, name, key, size);
    }

    public Optional<CommentFile> file(long deal, long id) {
        return db.sql("""
                        select f.id, f.comment_id, f.file_name, f.storage_key, f.file_size from crm_deal_comment_file f
                        join crm_deal_comment c on c.id = f.comment_id
                        where c.deal_id = :deal and c.deleted = false and f.id = :id
                        """).param("deal", deal).param("id", id).query(CommentFile.class).optional();
    }

    // ---- роли и типы цены ----

    public List<DictionaryItem> dictionary(String team, Kind kind) {
        return db.sql("select id, name, active from crm_deal_dictionary where team_code = :team and kind = :kind order by id")
                .param("team", team).param("kind", kind.name()).query(DictionaryItem.class).list();
    }

    public void addDictionary(String team, Kind kind, String name) {
        sql.update("insert into crm_deal_dictionary (team_code, kind, name) values (?, ?, ?)", team, kind.name(), name);
    }

    public int activateDictionary(String team, Kind kind, long id, boolean active) {
        return sql.update("update crm_deal_dictionary set active = ? where id = ? and team_code = ? and kind = ?",
                active, id, team, kind.name());
    }

    // ---- статусы портала ----

    public List<PortalStatus> portalStatuses(String team) {
        return db.sql("""
                        select m.id, m.name, m.group_name, m.pipeline_id, p.name pipeline_name, m.stage_id, s.name stage_name,
                               s.is_active stage_active, m.state, m.outcome
                        from crm_portal_status m join crm_pipeline p on p.id = m.pipeline_id join crm_stage s on s.id = m.stage_id
                        where m.team_code = :team order by m.group_name, m.name, m.id
                        """).param("team", team).query(PortalStatus.class).list();
    }

    /** Статусы портала, которые уже стоят на сделках, но не сопоставлены. */
    public List<UnmappedStatus> unmappedStatuses(String team) {
        return db.sql("""
                        select d.legacy_status name, count(*) deals from crm_deal d join crm_company c on c.id = d.company_id
                        where c.team_code = :team and d.deleted = false and d.legacy_status <> ''
                          and not exists (select 1 from crm_portal_status m where m.team_code = :team and lower(m.name) = lower(d.legacy_status))
                        group by d.legacy_status order by count(*) desc, d.legacy_status
                        """).param("team", team).query(UnmappedStatus.class).list();
    }

    public void addPortalStatus(String team, String name, String group, long pipeline, long stage, State state, String outcome) {
        sql.update("""
                insert into crm_portal_status (team_code, name, group_name, pipeline_id, stage_id, state, outcome)
                values (?, ?, ?, ?, ?, ?, ?)
                """, team, name, group, pipeline, stage, state.name(), outcome);
    }

    public void editPortalStatus(long id, String name, String group, long pipeline, long stage, State state, String outcome) {
        sql.update("""
                update crm_portal_status set name = ?, group_name = ?, pipeline_id = ?, stage_id = ?, state = ?, outcome = ? where id = ?
                """, name, group, pipeline, stage, state.name(), outcome, id);
    }

    public int removePortalStatus(String team, long id) {
        return sql.update("delete from crm_portal_status where team_code = ? and id = ?", team, id);
    }

    // ---- мероприятия ----

    public List<MarketingEvent> marketingEvents(String team) {
        return db.sql("""
                        select e.id, e.name, e.held_on, e.place, e.active,
                          (select count(*) from crm_deal_marketing m join crm_deal d on d.id = m.deal_id
                           where m.event_id = e.id and d.deleted = false) deals,
                          (select count(*) from crm_company_marketing m join crm_company c on c.id = m.company_id
                           where m.event_id = e.id and c.deleted = false) companies
                        from crm_marketing_event e where e.team_code = :team order by e.held_on desc nulls last, e.name, e.id
                        """).param("team", team).query(MarketingEvent.class).list();
    }

    /** Для списков выбора: без подсчета сделок и компаний. */
    public List<Option> marketingOptions(String team, boolean onlyActive) {
        return db.sql("select id, name from crm_marketing_event where team_code = :team" + (onlyActive ? " and active = true" : "")
                + " order by held_on desc nulls last, name, id").param("team", team).query(Option.class).list();
    }

    public void addMarketingEvent(String team, String name, LocalDate day, String place) {
        sql.update("insert into crm_marketing_event (team_code, name, held_on, place) values (?, ?, ?, ?)", team, name, day, place);
    }

    public boolean marketingNameTaken(String team, String name) {
        return db.sql("select count(*) from crm_marketing_event where team_code = :team and lower(name) = :name")
                .param("team", team).param("name", name.toLowerCase(Locale.ROOT)).query(Long.class).single() > 0;
    }

    public int activateMarketingEvent(String team, long id, boolean active) {
        return sql.update("update crm_marketing_event set active = ? where id = ? and team_code = ?", active, id, team);
    }

    public List<Option> linkedMarketing(MarketingTarget target, long id) {
        return db.sql("select e.id, e.name from " + target.table + " m join crm_marketing_event e on e.id = m.event_id where m."
                + target.column + " = :id order by e.held_on desc nulls last, e.name, e.id").param("id", id).query(Option.class).list();
    }

    public void linkMarketing(MarketingTarget target, long id, long event) {
        sql.update("insert into " + target.table + " (" + target.column + ", event_id) values (?, ?)", id, event);
    }

    public int unlinkMarketing(MarketingTarget target, long id, long event) {
        return sql.update("delete from " + target.table + " where " + target.column + " = ? and event_id = ?", id, event);
    }

    // ---- сохраненные виды ----

    public List<SavedView> views(long user) {
        return db.sql("select id, name, query from crm_saved_view where user_id = :user order by lower(name), id")
                .param("user", user).query(SavedView.class).list();
    }

    public void saveView(long user, String name, String query) {
        if (sql.update("update crm_saved_view set query = ? where user_id = ? and name = ?", query, user, name) == 0) {
            sql.update("insert into crm_saved_view (user_id, name, query) values (?, ?, ?)", user, name, query);
        }
    }

    public int removeView(long user, long id) {
        return sql.update("delete from crm_saved_view where user_id = ? and id = ?", user, id);
    }

    private long insert(String statement, Object... args) {
        var key = new GeneratedKeyHolder();
        db.sql(statement).params(args).update(key, "id");
        return key.getKey().longValue();
    }
}
