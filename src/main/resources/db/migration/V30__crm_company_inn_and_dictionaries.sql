-- ИНН компании: 10 цифр (юрлицо) или 12 (ИП). Пустая строка - не указан.
alter table crm_company add column inn varchar(12) not null default '';
create index ix_crm_company_inn on crm_company (inn);

-- Справочники полей компании (тип, регион, отрасль, канал) по командам.
-- value_key - значение в нижнем регистре, чтобы "Телеком" и "телеком" были одним значением.
create table crm_dictionary (
    team_code varchar(40) not null references crm_team (code),
    kind varchar(20) not null check (kind in ('CATEGORY', 'REGION', 'INDUSTRY', 'CHANNEL')),
    value_key varchar(100) not null,
    label varchar(100) not null,
    primary key (team_code, kind, value_key)
);

-- Значения, которые уже есть в компаниях, сразу попадают в справочники.
insert into crm_dictionary (team_code, kind, value_key, label)
select team_code, 'CATEGORY', lower(category), min(category) from crm_company
where deleted = false and category <> '' group by team_code, lower(category);
insert into crm_dictionary (team_code, kind, value_key, label)
select team_code, 'REGION', lower(region), min(region) from crm_company
where deleted = false and region <> '' group by team_code, lower(region);
insert into crm_dictionary (team_code, kind, value_key, label)
select team_code, 'INDUSTRY', lower(industry), min(industry) from crm_company
where deleted = false and industry <> '' group by team_code, lower(industry);
insert into crm_dictionary (team_code, kind, value_key, label)
select team_code, 'CHANNEL', lower(channel), min(channel) from crm_company
where deleted = false and channel <> '' group by team_code, lower(channel);
