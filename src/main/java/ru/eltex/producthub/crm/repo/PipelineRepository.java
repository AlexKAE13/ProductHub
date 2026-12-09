package ru.eltex.producthub.crm.repo;

import static ru.eltex.producthub.crm.domain.DealForms.clean;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.crm.domain.DealData.Pipeline;
import ru.eltex.producthub.crm.domain.DealData.Rule;
import ru.eltex.producthub.crm.domain.DealData.Stage;
import ru.eltex.producthub.crm.domain.DealForms.RuleForm;
import ru.eltex.producthub.crm.domain.DealForms.StageForm;

@Repository
public class PipelineRepository {

    private static final String PIPELINE = "select id, name, is_published published, draft_version from crm_pipeline";
    private static final String STAGE = """
            select s.id, s.name, s.hint, s.sort_order, s.is_active active, s.draft_name, s.draft_hint, s.draft_order,
            s.draft_active, s.replacement_id,
            """;

    private final JdbcClient db;
    private final JdbcTemplate sql;

    public PipelineRepository(JdbcClient db, JdbcTemplate sql) {
        this.db = db;
        this.sql = sql;
    }

    public List<Pipeline> pipelines(String team, boolean includeDraft) {
        return db.sql(PIPELINE + " where team_code = :team and (:draft = true or is_published = true) order by id")
                .param("team", team).param("draft", includeDraft).query(Pipeline.class).list();
    }

    public Optional<Pipeline> find(String team, long id, boolean lock) {
        return db.sql(PIPELINE + " where team_code = :team and id = :id" + (lock ? " for update" : ""))
                .param("team", team).param("id", id).query(Pipeline.class).optional();
    }

    public List<Stage> stages(long id, boolean draft) {
        String count = draft ? """
                (select count(*) from crm_deal d where d.pipeline_id = s.pipeline_id and d.stage_id = s.id and d.state <> 'CLOSED' and d.deleted = false)
                """ : "0";
        return db.sql(STAGE + count + """
                 open_deals from crm_stage s where s.pipeline_id = :id
                """ + (draft ? " order by s.draft_order, s.id" : " and s.is_active = true order by s.sort_order, s.id"))
                .param("id", id).query(Stage.class).list();
    }

    public List<Stage> knownStages(long id) {
        return db.sql(STAGE + """
                0 open_deals from crm_stage s where s.pipeline_id = :id and s.name <> ''
                order by s.is_active desc, s.sort_order, s.id
                """).param("id", id).query(Stage.class).list();
    }

    public List<Rule> rules(long id, boolean draft) {
        return db.sql("""
                        select from_stage, to_stage, required_field, needs_next, task_title, task_days, task_assignee
                        from crm_transition_rule where pipeline_id = :id and is_draft = :draft order by from_stage, to_stage
                        """).param("id", id).param("draft", draft).query(Rule.class).list();
    }

    public long add(String team, String name) {
        return insert("insert into crm_pipeline (team_code, name) values (?, ?)", team, name);
    }

    public void addStage(long pipeline, String name, String hint, int order) {
        sql.update("insert into crm_stage (pipeline_id, draft_name, draft_hint, draft_order) values (?, ?, ?, ?)", pipeline, name, hint, order);
    }

    public void editStage(long pipeline, long stage, StageForm form) {
        sql.update("""
                update crm_stage set draft_name = ?, draft_hint = ?, draft_order = ?, draft_active = ?, replacement_id = ?
                where pipeline_id = ? and id = ?
                """, clean(form.name()), clean(form.hint()), form.order(), Boolean.TRUE.equals(form.active()), form.replacement(), pipeline, stage);
    }

    public void saveRule(long pipeline, RuleForm f) {
        removeRule(pipeline, f.from(), f.to());
        sql.update("""
                insert into crm_transition_rule (pipeline_id, from_stage, to_stage, is_draft, required_field, needs_next,
                task_title, task_days, task_assignee) values (?, ?, ?, true, ?, ?, ?, ?, ?)
                """, pipeline, f.from(), f.to(), f.requiredField() == null ? "" : f.requiredField().name(),
                Boolean.TRUE.equals(f.needsNext()), clean(f.taskTitle()), f.taskDays(), f.taskAssignee().name());
    }

    public void removeRule(long pipeline, long from, long to) {
        sql.update("delete from crm_transition_rule where pipeline_id = ? and from_stage = ? and to_stage = ? and is_draft = true",
                pipeline, from, to);
    }

    public List<Long> atStage(long pipeline, long stage) {
        return db.sql("""
                        select id from crm_deal where pipeline_id = :pipeline and stage_id = :stage
                        and state <> 'CLOSED' and deleted = false order by id for update
                        """).param("pipeline", pipeline).param("stage", stage).query(Long.class).list();
    }

    public void draftOrder(long pipeline, long stage, int position) {
        db.sql("update crm_stage set draft_order = :position where pipeline_id = :pipeline and id = :stage")
                .param("position", position).param("pipeline", pipeline).param("stage", stage).update();
    }

    public void nextRevision(long id) {
        sql.update("update crm_pipeline set draft_version = draft_version + 1 where id = ?", id);
    }

    public void publish(long id) {
        sql.update("""
                update crm_stage set name = draft_name, hint = draft_hint, sort_order = draft_order, is_active = draft_active where pipeline_id = ?
                """, id);
        sql.update("delete from crm_transition_rule where pipeline_id = ? and is_draft = false", id);
        sql.update("""
                insert into crm_transition_rule (pipeline_id, from_stage, to_stage, is_draft, required_field, needs_next,
                    task_title, task_days, task_assignee)
                select r.pipeline_id, r.from_stage, r.to_stage, false, r.required_field, r.needs_next,
                    r.task_title, r.task_days, r.task_assignee
                from crm_transition_rule r join crm_stage f on f.id = r.from_stage join crm_stage t on t.id = r.to_stage
                where r.pipeline_id = ? and r.is_draft = true and f.is_active = true and t.is_active = true
                """, id);
        sql.update("update crm_pipeline set is_published = true, draft_version = draft_version + 1 where id = ?", id);
    }

    private long insert(String statement, Object... args) {
        var key = new GeneratedKeyHolder();
        db.sql(statement).params(args).update(key, "id");
        return key.getKey().longValue();
    }
}
