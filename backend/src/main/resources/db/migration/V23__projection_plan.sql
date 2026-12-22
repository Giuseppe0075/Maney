-- The assumptions of the net worth projection, one row per user who changed them. V22 is taken by a branch kept aside
-- (feature/share-csv-iphone).
create table projection_plan (
    user_id     bigint primary key,
    monthly     numeric(19, 4),
    growth_pct  numeric(5, 2) not null,
    years       integer       not null,
    goal        numeric(19, 4),
    constraint fk_projection_plan_user foreign key (user_id) references app_user (id),
    constraint ck_projection_plan_monthly check (monthly is null or monthly >= 0),
    constraint ck_projection_plan_growth check (growth_pct between -10 and 20),
    constraint ck_projection_plan_years check (years between 1 and 50),
    constraint ck_projection_plan_goal check (goal is null or goal > 0)
);
