create table crm_company_map (
    company_id bigint not null references crm_company (id),
    map_kind varchar(12) not null check (map_kind in ('STRUCTURE', 'PEOPLE')),
    context_key varchar(24) not null,
    diagram_json text not null,
    version bigint not null,
    primary key (company_id, map_kind, context_key),
    check (map_kind = 'PEOPLE' or context_key = 'company')
);
