-- Customizable dashboard: the widgets and their positions per breakpoint, one row per user who saved a layout.
-- Without a row the frontend shows its default layout. See docs/dashboard-widgets.md.
create table dashboard_layout (
    user_id    bigint primary key,
    layout     jsonb                       not null,
    updated_at timestamp(6) with time zone not null,
    constraint fk_dashboard_layout_user foreign key (user_id) references app_user (id)
);
