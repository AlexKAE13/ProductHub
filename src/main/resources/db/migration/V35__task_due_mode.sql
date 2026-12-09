-- Срок задачи: "до даты" (BEFORE) или "в день" (ON_DAY), как в задачах сделок CRM.
-- Все существующие задачи считались сроком "до", поэтому по умолчанию BEFORE.
alter table task add column due_mode varchar(10) not null default 'BEFORE';
