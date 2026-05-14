alter table recipes
    add column if not exists public_id serial,
    add column if not exists cooking_time_minutes integer,
    add column if not exists servings integer,
    add column if not exists difficulty text,
    add column if not exists image_key text;

create unique index if not exists ux_recipes_public_id
    on recipes (public_id);

alter table recipe_ingredients
    alter column name_item_id drop not null,
    alter column quantity drop not null,
    add column if not exists catalog_item_id uuid references catalog_items(id) on delete restrict,
    add column if not exists display_amount text,
    add column if not exists ingredient_kind text not null default 'product',
    add column if not exists is_required_for_availability boolean not null default true,
    add column if not exists position integer;

insert into measurement_units (code, dimension)
values
    ('g', 'weight'),
    ('ml', 'volume'),
    ('pcs', 'count')
on conflict (code) do nothing;

insert into catalog_items (name, normalized_name, image_key)
select name, lower(name), image_key
from (values
    ('Яйца', 'protein'), ('Картофель', 'vegetables'), ('Морковь', 'vegetables'),
    ('Лук', 'vegetables'), ('Овсянка', 'grains'), ('Сметана', 'sour_milk'),
    ('Йогурт', 'sour_milk'), ('Творог', 'cheese'), ('Курица', 'poultry'),
    ('Рыба', 'fish'), ('Рис', 'grains'), ('Гречка', 'grains'),
    ('Макароны', 'pasta'), ('Паста', 'pasta'), ('Хлеб', 'bakery'),
    ('Помидоры', 'vegetables'), ('Огурцы', 'vegetables'), ('Зелень', 'greens'),
    ('Грибы', 'mushrooms'), ('Яблоки', 'fruits'), ('Бананы', 'fruits'),
    ('Ягоды', 'berries'), ('Молоко', 'milk'), ('Сыр', 'cheese'),
    ('Кефир', 'sour_milk'), ('Говядина', 'meat'), ('Фарш', 'meat'),
    ('Капуста', 'vegetables'), ('Свекла', 'vegetables'), ('Фасоль', 'vegetables')
) as seed(name, image_key)
on conflict (normalized_name) do nothing;

insert into catalog_item_tags (catalog_item_id, tag_id)
select ci.id, t.id
from catalog_items ci
join tags t on t.scope = 'global' and t.code = ci.image_key
on conflict do nothing;

with recipe_seed(title, description, minutes, servings, difficulty, image_key, tag_codes) as (
    values
    ('Омлет с сыром', 'Быстрый завтрак из яиц, молока и сыра.', 15, 2, 'easy', 'cheese', array['protein','cheese','milk']),
    ('Сырники', 'Нежные сырники из творога для завтрака.', 25, 2, 'easy', 'cheese', array['cheese','sweet']),
    ('Паста с сыром', 'Простая паста с сыром на каждый день.', 20, 2, 'easy', 'pasta', array['pasta','cheese']),
    ('Рис с курицей', 'Сытное блюдо из риса и курицы.', 35, 3, 'medium', 'poultry', array['grains','poultry','protein']),
    ('Гречка с грибами', 'Гречка с грибами и луком.', 30, 2, 'easy', 'grains', array['grains','mushrooms','vegetarian']),
    ('Овощной салат', 'Легкий салат из свежих овощей.', 10, 2, 'easy', 'vegetables', array['vegetables','greens','diet']),
    ('Рыба с овощами', 'Рыба с овощами для простого ужина.', 30, 2, 'medium', 'fish', array['fish','vegetables','protein']),
    ('Курица с картофелем', 'Домашняя курица с картофелем.', 45, 3, 'medium', 'poultry', array['poultry','vegetables']),
    ('Овсянка с бананом', 'Быстрая сладкая овсянка.', 10, 1, 'easy', 'grains', array['grains','fruits','sweet']),
    ('Йогурт с ягодами', 'Легкий завтрак из йогурта и ягод.', 5, 1, 'easy', 'berries', array['sour_milk','berries','sweet']),
    ('Тосты с сыром', 'Горячие тосты с сыром.', 10, 1, 'easy', 'bakery', array['bakery','cheese']),
    ('Яичница с помидорами', 'Яичница с томатами и зеленью.', 15, 2, 'easy', 'protein', array['protein','vegetables','greens']),
    ('Кефирный смузи с бананом', 'Напиток из кефира, банана и ягод.', 7, 2, 'easy', 'sour_milk', array['sour_milk','fruits','berries']),
    ('Рис с рыбой', 'Простой рис с рыбой.', 30, 2, 'medium', 'fish', array['grains','fish','protein']),
    ('Паста с курицей', 'Сытная паста с курицей.', 30, 2, 'medium', 'pasta', array['pasta','poultry','protein']),
    ('Картофель с грибами', 'Жареный картофель с грибами.', 35, 2, 'easy', 'mushrooms', array['vegetables','mushrooms']),
    ('Творог с ягодами', 'Быстрый завтрак из творога и ягод.', 5, 1, 'easy', 'berries', array['cheese','berries','sweet']),
    ('Салат с курицей', 'Салат из курицы, овощей и зелени.', 20, 2, 'easy', 'poultry', array['poultry','vegetables','greens']),
    ('Овсянка с яблоком', 'Теплая овсянка с яблоком.', 12, 1, 'easy', 'grains', array['grains','fruits','sweet']),
    ('Яйца с сыром', 'Запеченные яйца с сыром.', 18, 2, 'easy', 'cheese', array['protein','cheese']),
    ('Рис с говядиной', 'Рис с говядиной и овощами.', 40, 3, 'medium', 'meat', array['meat','grains','vegetables']),
    ('Паста с помидорами', 'Паста с томатами и зеленью.', 25, 2, 'easy', 'pasta', array['pasta','vegetables','greens']),
    ('Гречка с курицей', 'Гречка с курицей для сытного обеда.', 35, 3, 'medium', 'grains', array['grains','poultry','protein']),
    ('Банан с йогуртом', 'Очень быстрый перекус.', 5, 1, 'easy', 'fruits', array['fruits','sour_milk','sweet']),
    ('Борщ без мяса', 'Овощной борщ из капусты, свеклы и картофеля.', 50, 4, 'medium', 'vegetables', array['vegetables','vegetarian','diet'])
)
insert into recipes (title, description, scope, is_readonly, cooking_time_minutes, servings, difficulty, image_key)
select title, description, 'global', true, minutes, servings, difficulty, image_key
from recipe_seed
where not exists (
    select 1 from recipes r
    where r.scope = 'global' and lower(r.title) = lower(recipe_seed.title)
);

insert into recipe_tags (recipe_id, tag_id)
select r.id, t.id
from recipes r
join (
    values
    ('Омлет с сыром', array['protein','cheese','milk']), ('Сырники', array['cheese','sweet']),
    ('Паста с сыром', array['pasta','cheese']), ('Рис с курицей', array['grains','poultry','protein']),
    ('Гречка с грибами', array['grains','mushrooms','vegetarian']), ('Овощной салат', array['vegetables','greens','diet']),
    ('Рыба с овощами', array['fish','vegetables','protein']), ('Курица с картофелем', array['poultry','vegetables']),
    ('Овсянка с бананом', array['grains','fruits','sweet']), ('Йогурт с ягодами', array['sour_milk','berries','sweet']),
    ('Тосты с сыром', array['bakery','cheese']), ('Яичница с помидорами', array['protein','vegetables','greens']),
    ('Кефирный смузи с бананом', array['sour_milk','fruits','berries']), ('Рис с рыбой', array['grains','fish','protein']),
    ('Паста с курицей', array['pasta','poultry','protein']), ('Картофель с грибами', array['vegetables','mushrooms']),
    ('Творог с ягодами', array['cheese','berries','sweet']), ('Салат с курицей', array['poultry','vegetables','greens']),
    ('Овсянка с яблоком', array['grains','fruits','sweet']), ('Яйца с сыром', array['protein','cheese']),
    ('Рис с говядиной', array['meat','grains','vegetables']), ('Паста с помидорами', array['pasta','vegetables','greens']),
    ('Гречка с курицей', array['grains','poultry','protein']), ('Банан с йогуртом', array['fruits','sour_milk','sweet']),
    ('Борщ без мяса', array['vegetables','vegetarian','diet'])
) as rt(title, codes) on rt.title = r.title
join tags t on t.scope = 'global' and t.code = any(rt.codes)
on conflict do nothing;

with ingredient(recipe_title, position, catalog_name, amount, quantity, unit_code, kind, required, note) as (
    values
    ('Омлет с сыром',1,'Яйца','2 шт.',2,'pcs','product',true,null),('Омлет с сыром',2,'Молоко','50 мл',50,'ml','product',true,null),('Омлет с сыром',3,'Сыр','40 г',40,'g','product',true,null),('Омлет с сыром',4,null,'по вкусу',null,null,'spice',false,'Соль'),
    ('Сырники',1,'Творог','300 г',300,'g','product',true,null),('Сырники',2,'Яйца','1 шт.',1,'pcs','product',true,null),('Сырники',3,null,'1 ст. л.',null,null,'pantry',false,'Сахар'),
    ('Паста с сыром',1,'Паста','200 г',200,'g','product',true,null),('Паста с сыром',2,'Сыр','80 г',80,'g','product',true,null),('Паста с сыром',3,null,'по вкусу',null,null,'spice',false,'Соль'),
    ('Рис с курицей',1,'Рис','180 г',180,'g','product',true,null),('Рис с курицей',2,'Курица','250 г',250,'g','product',true,null),('Рис с курицей',3,'Морковь','1 шт.',1,'pcs','product',true,null),
    ('Гречка с грибами',1,'Гречка','180 г',180,'g','product',true,null),('Гречка с грибами',2,'Грибы','200 г',200,'g','product',true,null),('Гречка с грибами',3,'Лук','1 шт.',1,'pcs','product',true,null),
    ('Овощной салат',1,'Помидоры','2 шт.',2,'pcs','product',true,null),('Овощной салат',2,'Огурцы','2 шт.',2,'pcs','product',true,null),('Овощной салат',3,'Зелень','пучок',null,null,'product',true,null),
    ('Рыба с овощами',1,'Рыба','250 г',250,'g','product',true,null),('Рыба с овощами',2,'Помидоры','2 шт.',2,'pcs','product',true,null),('Рыба с овощами',3,null,'по вкусу',null,null,'spice',false,'Перец'),
    ('Курица с картофелем',1,'Курица','300 г',300,'g','product',true,null),('Курица с картофелем',2,'Картофель','4 шт.',4,'pcs','product',true,null),
    ('Овсянка с бананом',1,'Овсянка','60 г',60,'g','product',true,null),('Овсянка с бананом',2,'Молоко','200 мл',200,'ml','product',true,null),('Овсянка с бананом',3,'Бананы','1 шт.',1,'pcs','product',true,null),
    ('Йогурт с ягодами',1,'Йогурт','200 г',200,'g','product',true,null),('Йогурт с ягодами',2,'Ягоды','100 г',100,'g','product',true,null),
    ('Тосты с сыром',1,'Хлеб','2 ломтика',2,'pcs','product',true,null),('Тосты с сыром',2,'Сыр','60 г',60,'g','product',true,null),
    ('Яичница с помидорами',1,'Яйца','2 шт.',2,'pcs','product',true,null),('Яичница с помидорами',2,'Помидоры','1 шт.',1,'pcs','product',true,null),('Яичница с помидорами',3,'Зелень','по вкусу',null,null,'product',false,null),
    ('Кефирный смузи с бананом',1,'Кефир','200 мл',200,'ml','product',true,null),('Кефирный смузи с бананом',2,'Бананы','1 шт.',1,'pcs','product',true,null),('Кефирный смузи с бананом',3,'Ягоды','50 г',50,'g','product',false,null),
    ('Рис с рыбой',1,'Рис','180 г',180,'g','product',true,null),('Рис с рыбой',2,'Рыба','250 г',250,'g','product',true,null),
    ('Паста с курицей',1,'Паста','200 г',200,'g','product',true,null),('Паста с курицей',2,'Курица','250 г',250,'g','product',true,null),('Паста с курицей',3,'Сыр','40 г',40,'g','product',false,null),
    ('Картофель с грибами',1,'Картофель','4 шт.',4,'pcs','product',true,null),('Картофель с грибами',2,'Грибы','200 г',200,'g','product',true,null),('Картофель с грибами',3,'Лук','1 шт.',1,'pcs','product',true,null),
    ('Творог с ягодами',1,'Творог','200 г',200,'g','product',true,null),('Творог с ягодами',2,'Ягоды','100 г',100,'g','product',true,null),
    ('Салат с курицей',1,'Курица','200 г',200,'g','product',true,null),('Салат с курицей',2,'Огурцы','1 шт.',1,'pcs','product',true,null),('Салат с курицей',3,'Помидоры','1 шт.',1,'pcs','product',true,null),
    ('Овсянка с яблоком',1,'Овсянка','60 г',60,'g','product',true,null),('Овсянка с яблоком',2,'Яблоки','1 шт.',1,'pcs','product',true,null),('Овсянка с яблоком',3,'Молоко','150 мл',150,'ml','product',false,null),
    ('Яйца с сыром',1,'Яйца','2 шт.',2,'pcs','product',true,null),('Яйца с сыром',2,'Сыр','60 г',60,'g','product',true,null),
    ('Рис с говядиной',1,'Рис','180 г',180,'g','product',true,null),('Рис с говядиной',2,'Говядина','250 г',250,'g','product',true,null),('Рис с говядиной',3,'Морковь','1 шт.',1,'pcs','product',false,null),
    ('Паста с помидорами',1,'Паста','200 г',200,'g','product',true,null),('Паста с помидорами',2,'Помидоры','2 шт.',2,'pcs','product',true,null),('Паста с помидорами',3,'Зелень','по вкусу',null,null,'product',false,null),
    ('Гречка с курицей',1,'Гречка','180 г',180,'g','product',true,null),('Гречка с курицей',2,'Курица','250 г',250,'g','product',true,null),
    ('Банан с йогуртом',1,'Бананы','1 шт.',1,'pcs','product',true,null),('Банан с йогуртом',2,'Йогурт','150 г',150,'g','product',true,null),
    ('Борщ без мяса',1,'Капуста','250 г',250,'g','product',true,null),('Борщ без мяса',2,'Свекла','1 шт.',1,'pcs','product',true,null),('Борщ без мяса',3,'Картофель','2 шт.',2,'pcs','product',true,null),('Борщ без мяса',4,null,'по вкусу',null,null,'spice',false,'Соль')
)
insert into recipe_ingredients (recipe_id, catalog_item_id, quantity, unit_id, display_amount, ingredient_kind, is_required_for_availability, position, note)
select r.id, ci.id, ingredient.quantity, mu.id, ingredient.amount, ingredient.kind, ingredient.required, ingredient.position, ingredient.note
from ingredient
join recipes r on r.title = ingredient.recipe_title and r.scope = 'global'
left join catalog_items ci on ingredient.catalog_name is not null and ci.normalized_name = lower(ingredient.catalog_name)
left join measurement_units mu on mu.code = ingredient.unit_code
where not exists (
    select 1 from recipe_ingredients ri
    where ri.recipe_id = r.id and ri.position = ingredient.position
);

with steps(recipe_title, step_order, instruction_text) as (
    select title, 1, 'Подготовьте ингредиенты: вымойте, очистите и нарежьте продукты.' from recipes where scope = 'global'
    union all
    select title, 2, 'Приготовьте основные продукты до готовности, помешивая по необходимости.' from recipes where scope = 'global'
    union all
    select title, 3, 'Смешайте, доведите до вкуса и подавайте теплым или свежим.' from recipes where scope = 'global'
)
insert into recipe_steps (recipe_id, step_order, instruction_text)
select r.id, steps.step_order, steps.instruction_text
from steps
join recipes r on r.title = steps.recipe_title and r.scope = 'global'
where not exists (
    select 1 from recipe_steps rs
    where rs.recipe_id = r.id and rs.step_order = steps.step_order
);
