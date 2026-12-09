alter table crm_deal_task add column status varchar(20) not null default 'NEW';
update crm_deal_task set status = 'DONE' where done_at is not null;
alter table crm_deal_task add constraint crm_task_status_check check (status in ('NEW','IN_PROGRESS','REVIEW','DONE'));
alter table crm_deal_task add column archived boolean not null default false;
