package ru.eltex.producthub.crm.repo;

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CompanyMapRepository {

    public record Saved(long version, String diagram) {
    }

    private final JdbcClient db;

    public CompanyMapRepository(JdbcClient db) {
        this.db = db;
    }

    public Optional<Saved> find(long company, String kind, String context) {
        return db.sql("""
                        select version, diagram_json from crm_company_map
                        where company_id = :company and map_kind = :kind and context_key = :context
                        """).param("company", company).param("kind", kind).param("context", context)
                .query((rs, row) -> new Saved(rs.getLong("version"), rs.getString("diagram_json"))).optional();
    }

    public void insert(long company, String kind, String context, String diagram) {
        db.sql("""
                        insert into crm_company_map (company_id, map_kind, context_key, diagram_json, version)
                        values (:company, :kind, :context, :diagram, 1)
                        """).param("company", company).param("kind", kind).param("context", context)
                .param("diagram", diagram).update();
    }

    public void update(long company, String kind, String context, String diagram, long version) {
        db.sql("""
                        update crm_company_map set diagram_json = :diagram, version = :version
                        where company_id = :company and map_kind = :kind and context_key = :context
                        """).param("company", company).param("kind", kind).param("context", context)
                .param("diagram", diagram).param("version", version).update();
    }
}
