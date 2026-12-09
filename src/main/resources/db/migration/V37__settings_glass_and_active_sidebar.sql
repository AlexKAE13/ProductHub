-- Прозрачность интерфейса (матовое стекло, 0-100) и режим "Активный сайдбар".
alter table user_setting add column glass integer not null default 30;
alter table user_setting add column sidebar_active boolean not null default false;
