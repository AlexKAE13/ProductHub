-- Запоминание выбора "Все сделки / Мои" на странице сделок (руководитель, между сеансами).
create table crm_deal_scope_pref (
    user_id bigint primary key references app_user (id),
    mine boolean not null default false
);
