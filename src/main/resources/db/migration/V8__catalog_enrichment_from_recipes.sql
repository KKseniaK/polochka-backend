-- Расширение глобального справочника продуктами, найденными в русифицированном наборе рецептов.
-- Источник: polochka_catalog_enrichment_suggestions.csv.
-- Добавляются только продукты-кандидаты; pantry/spice ингредиенты вроде соли, воды и специй в каталог не включаются.

insert into catalog_items (name, normalized_name, image_key)
select name, normalized_name, image_key
from (values
    ('Чеснок', 'чеснок', 'vegetables'),
    ('Лайм', 'лайм', 'fruits'),
    ('Лимон', 'лимон', 'fruits'),
    ('Острый перец', 'острый перец', 'hot'),
    ('Горошек', 'горошек', 'vegetables'),
    ('Кукуруза', 'кукуруза', 'vegetables'),
    ('Мёд', 'мед', 'sweet'),
    ('Сливки', 'сливки', 'milk'),
    ('Авокадо', 'авокадо', 'fruits'),
    ('Апельсин', 'апельсин', 'fruits'),
    ('Брокколи', 'брокколи', 'vegetables'),
    ('Мука', 'мука', 'grains'),
    ('Панировочные сухари', 'панировочные сухари', 'bakery'),
    ('Кейл', 'кейл', 'greens'),
    ('Креветки', 'креветки', 'seafood'),
    ('Листовой салат', 'листовой салат', 'greens'),
    ('Сельдерей', 'сельдерей', 'vegetables'),
    ('Томатная паста', 'томатная паста', 'vegetables'),
    ('Томатный соус', 'томатный соус', 'vegetables'),
    ('Шпинат', 'шпинат', 'greens'),
    ('Изюм', 'изюм', 'sweet'),
    ('Орехи', 'орехи', 'protein'),
    ('Цветная капуста', 'цветная капуста', 'vegetables')
) as seed(name, normalized_name, image_key)
on conflict (normalized_name) do nothing;

insert into catalog_item_tags (catalog_item_id, tag_id)
select ci.id, t.id
from catalog_items ci
join tags t on t.scope = 'global' and t.code = ci.image_key
where ci.normalized_name in (
    'чеснок',
    'лайм',
    'лимон',
    'острый перец',
    'горошек',
    'кукуруза',
    'мед',
    'сливки',
    'авокадо',
    'апельсин',
    'брокколи',
    'мука',
    'панировочные сухари',
    'кейл',
    'креветки',
    'листовой салат',
    'сельдерей',
    'томатная паста',
    'томатный соус',
    'шпинат',
    'изюм',
    'орехи',
    'цветная капуста'
)
on conflict do nothing;
