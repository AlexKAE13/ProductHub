-- Полные реквизиты компании (как в карточке компании портала Eltex). Все поля необязательные:
-- пустая строка - не указано. Существующие компании не меняются.
alter table crm_company add column full_name varchar(500) not null default '';
alter table crm_company add column short_name varchar(200) not null default '';
alter table crm_company add column kpp varchar(9) not null default '';
alter table crm_company add column ogrn varchar(15) not null default '';
alter table crm_company add column country varchar(100) not null default '';
alter table crm_company add column macroregion varchar(100) not null default '';
alter table crm_company add column locality varchar(120) not null default '';
alter table crm_company add column activity_type varchar(100) not null default '';
alter table crm_company add column price_level varchar(100) not null default '';
alter table crm_company add column work_terms varchar(2000) not null default '';

-- Признаки компании: черный список, архив, запрет регистрации проектов (новые сделки не создаются).
alter table crm_company add column blacklisted boolean not null default false;
alter table crm_company add column blacklist_reason varchar(600) not null default '';
alter table crm_company add column archived boolean not null default false;
alter table crm_company add column projects_forbidden boolean not null default false;
alter table crm_company add column projects_forbidden_reason varchar(600) not null default '';

-- КПП и ОГРН юрлица; КПП филиала. Головная организация и филиал с одним ИНН различаются КПП.
alter table crm_legal_entity add column kpp varchar(9) not null default '';
alter table crm_legal_entity add column ogrn varchar(15) not null default '';
alter table crm_site add column kpp varchar(9) not null default '';

create index ix_crm_company_ogrn on crm_company (ogrn);

-- Внешние идентификаторы записей (портал Eltex, Megaplan, 1С). Одна таблица для всех сущностей.
create table external_ref (
    system varchar(16) not null check (system in ('PORTAL', 'MEGAPLAN', 'ONEC')),
    entity_type varchar(32) not null,
    external_id varchar(80) not null,
    entity_id bigint not null,
    external_key varchar(200) not null default '',
    synced_hash varchar(80) not null default '',
    synced_at timestamp,
    primary key (system, entity_type, external_id)
);
create index ix_external_ref_entity on external_ref (entity_type, entity_id);
