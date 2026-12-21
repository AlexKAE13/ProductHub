-- Оплата сделки: сумма оборудования (если пусто, считаем всю сумму сделки), дата оплаты вручную и дата из 1С.
alter table crm_deal add column equipment_amount numeric(17,2);
alter table crm_deal add column paid_on date;
alter table crm_deal add column paid_on_1c date;
alter table crm_deal add constraint crm_deal_equipment_check check (equipment_amount is null or equipment_amount >= 0);
create index ix_deal_paid on crm_deal (state, outcome, paid_on_1c, paid_on);

-- План продаж на месяц в рублях. user_id = 0 - план всего отдела (команды), иначе план менеджера.
create table crm_sales_plan (
    team_code varchar(40) not null references crm_team (code),
    user_id bigint not null default 0,
    plan_year integer not null check (plan_year between 2000 and 2100),
    plan_month integer not null check (plan_month between 1 and 12),
    amount_rub numeric(17,2) not null check (amount_rub >= 0),
    updated_at timestamp not null default current_timestamp,
    primary key (team_code, user_id, plan_year, plan_month)
);

-- Настройки плана: курс доллара (по умолчанию 90).
create table crm_plan_setting (
    code varchar(40) primary key,
    setting_value varchar(100) not null
);
insert into crm_plan_setting (code, setting_value) values ('usd_rate', '90');
