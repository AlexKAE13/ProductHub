package ru.eltex.producthub.mail.repo;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.mail.domain.MailTemplate;
import ru.eltex.producthub.mail.domain.MailTemplateForm;

@Repository
public class MailTemplateRepository {

    private static final RowMapper<MailTemplate> ROW = (rs, n) -> new MailTemplate(rs.getLong("id"),
            rs.getObject("owner_id", Long.class), rs.getString("name"), rs.getString("subject"), rs.getString("body"));

    private final JdbcClient db;

    public MailTemplateRepository(JdbcClient db) {
        this.db = db;
    }

    /** Общие шаблоны команды и личные шаблоны пользователя, сначала общие. */
    public List<MailTemplate> visible(String team, long user) {
        return db.sql("""
                select id, owner_id, name, subject, body from mail_template
                where team_code = :team and deleted = false and (owner_id is null or owner_id = :user)
                order by case when owner_id is null then 0 else 1 end, id
                """).param("team", team).param("user", user).query(ROW).list();
    }

    public Optional<MailTemplate> visible(String team, long user, long id) {
        return db.sql("""
                select id, owner_id, name, subject, body from mail_template
                where id = :id and team_code = :team and deleted = false and (owner_id is null or owner_id = :user)
                """).param("id", id).param("team", team).param("user", user).query(ROW).optional();
    }

    /** Были ли у команды общие шаблоны, включая удаленные: удаленный стартовый набор не должен возвращаться. */
    public boolean hadShared(String team) {
        return db.sql("select count(*) from mail_template where team_code = :team and owner_id is null")
                .param("team", team).query(Long.class).single() > 0;
    }

    /** Очередь на команду, чтобы стартовый набор не создался дважды. */
    public void lockTeam(String team) {
        db.sql("select code from crm_team where code = :team for update").param("team", team).query(String.class).single();
    }

    public void add(String team, Long owner, MailTemplateForm form) {
        db.sql("insert into mail_template (team_code, owner_id, name, subject, body) values (:team, :owner, :name, :subject, :body)")
                .param("team", team).param("owner", owner, java.sql.Types.BIGINT).param("name", form.name())
                .param("subject", form.subject()).param("body", form.body()).update();
    }

    public void update(long id, MailTemplateForm form) {
        db.sql("update mail_template set name = :name, subject = :subject, body = :body where id = :id")
                .param("name", form.name()).param("subject", form.subject()).param("body", form.body()).param("id", id).update();
    }

    public void delete(long id) {
        db.sql("update mail_template set deleted = true where id = :id").param("id", id).update();
    }
}
