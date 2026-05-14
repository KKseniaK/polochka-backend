alter table tags
    add column if not exists code text;

update tags
set code = lower(replace(name, ' ', '_'))
where code is null;

alter table tags
    alter column code set not null;

create unique index if not exists ux_tags_global_code_lower
    on tags (lower(code))
    where scope = 'global';

alter table user_profiles
    add column if not exists completed_onboarding boolean not null default false;

insert into tags (code, name, scope)
select code, name, 'global'
from (values
    ('gluten_free', 'gluten_free'),
    ('lactose_free', 'lactose_free'),
    ('vegan', 'vegan'),
    ('vegetarian', 'vegetarian'),
    ('protein', 'protein'),
    ('diet', 'diet'),
    ('fatty', 'fatty'),
    ('spicy', 'spicy'),
    ('sugar_free', 'sugar_free'),
    ('halal', 'halal'),
    ('milk', 'milk'),
    ('sour_milk', 'sour_milk'),
    ('cheese', 'cheese'),
    ('meat', 'meat'),
    ('fish', 'fish'),
    ('poultry', 'poultry'),
    ('seafood', 'seafood'),
    ('sausage', 'sausage'),
    ('vegetables', 'vegetables'),
    ('fruits', 'fruits'),
    ('greens', 'greens'),
    ('berries', 'berries'),
    ('mushrooms', 'mushrooms'),
    ('bakery', 'bakery'),
    ('pasta', 'pasta'),
    ('grains', 'grains'),
    ('coffee', 'coffee'),
    ('tea', 'tea'),
    ('sweet', 'sweet'),
    ('salty', 'salty'),
    ('hot', 'hot')
) as seed(code, name)
where not exists (
    select 1
    from tags
    where tags.scope = 'global'
      and lower(tags.code) = lower(seed.code)
);
