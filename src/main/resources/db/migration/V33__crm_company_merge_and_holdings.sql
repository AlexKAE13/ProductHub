-- Слияние дублей: карточка-дубль помечается удаленной и указывает, в какую компанию слита.
alter table crm_company add column merged_into_id bigint references crm_company (id);
-- Холдинг: головная организация компании.
alter table crm_company add column parent_id bigint references crm_company (id);
create index ix_crm_company_parent on crm_company (parent_id);

-- Связанные организации. Связь симметричная, хранится одной строкой: меньший id первым.
create table crm_company_relation (
    company_id bigint not null references crm_company (id),
    related_id bigint not null references crm_company (id),
    primary key (company_id, related_id),
    check (company_id < related_id)
);
create index ix_crm_company_relation_related on crm_company_relation (related_id);
