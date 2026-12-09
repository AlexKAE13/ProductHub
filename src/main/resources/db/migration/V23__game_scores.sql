create table game_score (
    user_id bigint not null,
    game varchar(16) not null,
    score bigint not null,
    primary key (user_id, game),
    constraint fk_game_score_user foreign key (user_id) references app_user (id),
    constraint ck_game_score_nonnegative check (score >= 0)
);
