alter table stock_items
    add column if not exists public_id serial;

create unique index if not exists ux_stock_items_public_id
    on stock_items(public_id);

alter table stock_items
    alter column created_at set default now();

alter table stock_events
    alter column happened_at set default now();

update stock_events
set reason = 'created'
where event_type = 'created'
  and reason is null;

insert into measurement_units (code, dimension)
values ('pcs', 'count')
on conflict (code) do nothing;

create table if not exists catalog_items (
    id uuid primary key default gen_random_uuid(),
    name text not null,
    normalized_name text not null unique,
    preferred_values jsonb not null default '{}'::jsonb,
    image_key text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table if not exists catalog_item_tags (
    catalog_item_id uuid not null references catalog_items(id) on delete cascade,
    tag_id uuid not null references tags(id) on delete cascade,
    primary key (catalog_item_id, tag_id)
);

create index if not exists ix_catalog_items_normalized_name
    on catalog_items(normalized_name);

insert into catalog_items (name, normalized_name, image_key)
select name, normalized_name, image_key
from (values
    ('Молоко', 'молоко', 'milk'),
    ('Йогурт', 'йогурт', 'milk'),
    ('Кефир', 'кефир', 'milk'),
    ('Творог', 'творог', 'cheese'),
    ('Сыр', 'сыр', 'cheese'),
    ('Яйца', 'яйца', 'protein'),
    ('Курица', 'курица', 'poultry'),
    ('Говядина', 'говядина', 'meat'),
    ('Рыба', 'рыба', 'fish'),
    ('Рис', 'рис', 'grains'),
    ('Гречка', 'гречка', 'grains'),
    ('Макароны', 'макароны', 'pasta'),
    ('Хлеб', 'хлеб', 'bakery'),
    ('Яблоки', 'яблоки', 'fruits'),
    ('Бананы', 'бананы', 'fruits'),
    ('Помидоры', 'помидоры', 'vegetables'),
    ('Огурцы', 'огурцы', 'vegetables'),
    ('Зелень', 'зелень', 'greens'),
    ('Клубника', 'клубника', 'berries'),
    ('Чай', 'чай', 'tea'),
    ('Кофе', 'кофе', 'coffee')
) as seed(name, normalized_name, image_key)
on conflict (normalized_name) do nothing;

insert into catalog_item_tags (catalog_item_id, tag_id)
select ci.id, t.id
from catalog_items ci
join tags t on t.scope = 'global' and t.code = ci.image_key
on conflict do nothing;
