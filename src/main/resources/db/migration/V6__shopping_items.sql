create table if not exists shopping_items (
    id uuid primary key default gen_random_uuid(),
    public_id serial,
    family_id uuid not null references families(id) on delete cascade,
    created_by_user_id uuid not null references app_users(id) on delete cascade,
    title text not null,
    status text not null default 'active',
    bought_by_user_id uuid references app_users(id) on delete set null,
    deleted_by_user_id uuid references app_users(id) on delete set null,
    version integer not null default 1,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create unique index if not exists ux_shopping_items_public_id
    on shopping_items(public_id);

create index if not exists ix_shopping_items_family_status
    on shopping_items(family_id, status);

create table if not exists shopping_history (
    id uuid primary key default gen_random_uuid(),
    public_id serial,
    family_id uuid not null references families(id) on delete cascade,
    shopping_item_id uuid references shopping_items(id) on delete set null,
    title text not null,
    event_type text not null,
    reason text not null,
    actor_user_id uuid not null references app_users(id) on delete cascade,
    created_by_user_id uuid references app_users(id) on delete set null,
    happened_at timestamptz not null default now()
);

create unique index if not exists ux_shopping_history_public_id
    on shopping_history(public_id);

create index if not exists ix_shopping_history_family_happened_at
    on shopping_history(family_id, happened_at);
