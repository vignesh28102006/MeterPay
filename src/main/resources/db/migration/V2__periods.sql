alter table subscription
    add column period_start timestamptz not null default date_trunc('month',now(),'UTC'),
    add column revision bigint not null default 0;
create table plan_segment (
    tenant text references subscription,
    cycle int not null,
    starts_at timestamptz not null,
    plan text not null check(plan in ('STARTER','PRO')),
    primary key (tenant,cycle,starts_at)
);
insert into plan_segment select tenant,cycle,period_start,plan from subscription;
alter table invoice add column period_start timestamptz, add column period_end timestamptz,
    add column base_cents bigint, add column included bigint, add column rate bigint;
