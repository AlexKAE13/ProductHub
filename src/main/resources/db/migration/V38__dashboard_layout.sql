-- Личный дашборд: раскладка виджетов пользователя и скрытые подсказки системы.

-- Раскладка: виджеты по порядку через запятую, у каждого размер, например "deals-open:S,deals-funnel:M".
-- Нет строки - пользователь видит шаблон своей роли.
create table dashboard_layout (
    user_id bigint primary key references app_user (id),
    widgets varchar(2000) not null,
    updated_at timestamp not null
);

-- Скрытая подсказка того же вида не показывается до hidden_until (7 дней).
create table dashboard_tip_hidden (
    user_id bigint not null references app_user (id),
    tip_key varchar(60) not null,
    hidden_until timestamp not null,
    primary key (user_id, tip_key)
);
