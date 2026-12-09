alter table crm_deal add column flag varchar(10) not null default 'NONE';
alter table crm_deal add constraint crm_deal_flag_check check (flag in ('NONE', 'YELLOW', 'RED'));
