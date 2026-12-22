create table subscription (
    tenant text primary key,
    plan text not null check(plan in ('STARTER','PRO')),
    cycle int not null default 1
);
insert into subscription(tenant,plan) values ('Acme','STARTER'), ('Orbit','PRO');

create table usage_event (
    tenant text references subscription,
    event_id uuid,
    cycle int not null,
    units bigint not null check(units > 0),
    received_at timestamptz default now(),
    primary key(tenant,event_id)
);
create index usage_by_cycle on usage_event(tenant,cycle);

create table invoice (
    tenant text references subscription,
    cycle int,
    plan text not null,
    units bigint not null,
    cents bigint not null check(cents>0),
    issued_at timestamptz default now(),
    primary key(tenant,cycle)
);
create table attempt (
    tenant text,
    request_id uuid,
    cycle int not null,
    approved boolean not null,
    created_at timestamptz default now(),
    primary key(tenant,request_id),
    foreign key(tenant,cycle) references invoice
);
create unique index single_settlement on attempt(tenant,cycle) where approved;

-- One row records both sides of a posting in the same currency.
create table journal (
    tenant text,
    cycle int,
    debit text,
    credit text not null,
    cents bigint not null check(cents>0),
    posted_at timestamptz default now(),
    primary key(tenant,cycle,debit),
    foreign key(tenant,cycle) references invoice,
    check ((debit='Receivable' and credit='Revenue') or
           (debit='Cash' and credit='Receivable'))
);
create function reject_edit() returns trigger language plpgsql as $$
begin
    raise exception 'Append only';
end; $$;
create trigger immutable_entries before update or delete on journal
for each row execute function reject_edit();
