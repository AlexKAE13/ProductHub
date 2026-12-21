-- PH-14: поля сделки для прогноза. Старым сделкам - значения по умолчанию (проект, категория "pipeline", даты нет).
alter table crm_deal add column deal_type varchar(16) not null default 'PROJECT';
alter table crm_deal add column manager_category varchar(16) not null default 'PIPELINE';
alter table crm_deal add column expected_payment_on date;
alter table crm_deal add constraint crm_deal_type_check check (deal_type in ('PROJECT','TENDER','STOCK','SERVICE'));
alter table crm_deal add constraint crm_deal_category_check check (manager_category in ('COMMIT','BEST_CASE','PIPELINE'));
create index ix_deal_expected_payment on crm_deal (state, expected_payment_on);

-- PH-15: связь сделки с линейками продуктов; доля суммы в процентах, сумма долей по сделке = 100.
create table crm_deal_line (
    deal_id bigint not null references crm_deal (id),
    line_id bigint not null references product_line (id),
    share_percent numeric(5,2) not null check (share_percent > 0 and share_percent <= 100),
    primary key (deal_id, line_id)
);
create index ix_deal_line_line on crm_deal_line (line_id, deal_id);
