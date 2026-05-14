create extension if not exists "pgcrypto";

-- =========================================================
-- USERS / FAMILIES
-- =========================================================

create table app_users (
    id uuid primary key default gen_random_uuid(),
    email text not null,
    created_at timestamptz not null default now()
);

create unique index ux_app_users_email_lower
    on app_users (lower(email));

create table families (
    id uuid primary key default gen_random_uuid(),
    name text not null,
    created_at timestamptz not null default now(),
    status text not null default 'active',
    constraint chk_families_status
        check (status in ('active', 'archived'))
);

create table memberships (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references app_users(id) on delete restrict,
    family_id uuid not null references families(id) on delete restrict,
    role text not null,
    joined_at timestamptz not null default now(),
    constraint chk_memberships_role
        check (role in ('owner', 'member')),
    constraint uq_memberships_family_user
        unique (family_id, user_id)
);

create index ix_memberships_user_id on memberships(user_id);
create index ix_memberships_family_id on memberships(family_id);

create table invitations (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references families(id) on delete restrict,
    email_invited text not null,
    token text not null unique,
    expires_at timestamptz not null,
    status text not null default 'pending',
    created_at timestamptz not null default now(),
    constraint chk_invitations_status
        check (status in ('pending', 'accepted', 'declined', 'expired', 'cancelled'))
);

create index ix_invitations_family_id on invitations(family_id);
create index ix_invitations_email_lower on invitations(lower(email_invited));
create index ix_invitations_expires_at on invitations(expires_at);

create table user_profiles (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null unique references app_users(id) on delete cascade,
    filter_mode text not null default 'warn',
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint chk_user_profiles_filter_mode
        check (filter_mode in ('hide_conflicts', 'warn', 'show_all'))
);

-- =========================================================
-- TAGS / USER PREFERENCES / USER RESTRICTIONS
-- =========================================================

create table tags (
    id uuid primary key default gen_random_uuid(),
    name text not null,
    scope text not null,
    family_id uuid references families(id) on delete restrict,
    created_at timestamptz not null default now(),
    constraint chk_tags_scope
        check (scope in ('global', 'family')),
    constraint chk_tags_scope_family
        check (
            (scope = 'global' and family_id is null)
            or
            (scope = 'family' and family_id is not null)
        )
);

create unique index ux_tags_global_name
    on tags (lower(name))
    where scope = 'global';

create unique index ux_tags_family_name
    on tags (family_id, lower(name))
    where scope = 'family';

create table user_restrictions (
    user_id uuid not null references app_users(id) on delete cascade,
    tag_id uuid not null references tags(id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (user_id, tag_id)
);

create index ix_user_restrictions_tag_id on user_restrictions(tag_id);

create table user_preferences (
    user_id uuid not null references app_users(id) on delete cascade,
    tag_id uuid not null references tags(id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (user_id, tag_id)
);

create index ix_user_preferences_tag_id on user_preferences(tag_id);

-- =========================================================
-- CATALOG / UNITS
-- =========================================================

create table measurement_units (
    id uuid primary key default gen_random_uuid(),
    code text not null unique,
    dimension text not null,
    constraint chk_measurement_units_dimension
        check (dimension in ('weight', 'volume', 'count'))
);

create table name_items (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references families(id) on delete restrict,
    name text not null,
    preferred_values jsonb not null default '{}'::jsonb,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint uq_name_items_family_name
        unique (family_id, name)
);

create index ix_name_items_family_id on name_items(family_id);

create table name_item_tags (
    name_item_id uuid not null references name_items(id) on delete cascade,
    tag_id uuid not null references tags(id) on delete cascade,
    primary key (name_item_id, tag_id)
);

-- =========================================================
-- INVENTORY
-- =========================================================

create table stock_items (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references families(id) on delete restrict,
    name_item_id uuid not null references name_items(id) on delete restrict,

    quantity numeric(12,3) not null,
    canonical_unit_id uuid not null references measurement_units(id) on delete restrict,

    input_quantity numeric(12,3) not null,
    input_unit_id uuid not null references measurement_units(id) on delete restrict,

    expiration_date timestamptz,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    status text not null default 'active',

    constraint chk_stock_items_quantity_nonnegative
        check (quantity >= 0),

    constraint chk_stock_items_input_quantity_positive
        check (input_quantity > 0),

    constraint chk_stock_items_status
        check (status in ('active', 'consumed', 'expired', 'discarded', 'deleted'))
);

create index ix_stock_items_family_id on stock_items(family_id);
create index ix_stock_items_name_item_id on stock_items(name_item_id);
create index ix_stock_items_status on stock_items(status);
create index ix_stock_items_expiration_date on stock_items(expiration_date);

create table stock_events (
    id uuid primary key default gen_random_uuid(),
    stock_item_id uuid not null references stock_items(id) on delete restrict,
    event_type text not null,
    delta_quantity numeric(12,3) not null,
    happened_at timestamptz not null default now(),
    reason text,
    constraint chk_stock_events_event_type
        check (event_type in ('created', 'updated', 'used', 'expired', 'discarded', 'deleted', 'restored'))
);

create index ix_stock_events_stock_item_id on stock_events(stock_item_id);
create index ix_stock_events_happened_at on stock_events(happened_at);

-- =========================================================
-- SHOPPING / FAMILY MESSAGES / PURCHASE HISTORY
-- =========================================================

create table shopping_list_items (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references families(id) on delete restrict,
    owner_user_id uuid not null references app_users(id) on delete restrict,
    name_item_id uuid references name_items(id) on delete restrict,
    title_text text,
    status text not null default 'planned',
    bought_by_user_id uuid references app_users(id) on delete restrict,
    bought_at timestamptz,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    is_deleted boolean not null default false,

    constraint chk_shopping_list_items_status
        check (status in ('planned', 'bought', 'cancelled')),

    constraint chk_shopping_list_items_title_or_name
        check (name_item_id is not null or title_text is not null)
);

create index ix_shopping_list_items_family_id on shopping_list_items(family_id);
create index ix_shopping_list_items_owner_user_id on shopping_list_items(owner_user_id);
create index ix_shopping_list_items_status on shopping_list_items(status);
create index ix_shopping_list_items_bought_by_user_id on shopping_list_items(bought_by_user_id);

create table family_messages (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references families(id) on delete restrict,
    sender_user_id uuid not null references app_users(id) on delete restrict,
    message_text text not null,
    message_type text not null default 'system',
    created_at timestamptz not null default now(),
    constraint chk_family_messages_type
        check (message_type in ('system', 'user_action', 'warning', 'info'))
);

create index ix_family_messages_family_id on family_messages(family_id);
create index ix_family_messages_created_at on family_messages(created_at);

create table purchase_history_entries (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references families(id) on delete restrict,
    shopping_list_item_id uuid references shopping_list_items(id) on delete set null,
    source_owner_user_id uuid references app_users(id) on delete set null,
    purchased_by_user_id uuid references app_users(id) on delete set null,
    name_item_id uuid references name_items(id) on delete set null,
    title_snapshot text not null,
    purchased_at timestamptz not null default now(),
    source_type text not null,
    constraint chk_purchase_history_entries_source_type
        check (source_type in ('shopping_list', 'manual'))
);

create index ix_purchase_history_entries_family_id on purchase_history_entries(family_id);
create index ix_purchase_history_entries_purchased_at on purchase_history_entries(purchased_at);
create index ix_purchase_history_entries_purchased_by_user_id on purchase_history_entries(purchased_by_user_id);

-- =========================================================
-- RECIPES
-- =========================================================

create table recipes (
    id uuid primary key default gen_random_uuid(),
    family_id uuid references families(id) on delete restrict,
    title text not null,
    description text,
    scope text not null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    is_readonly boolean not null default false,

    constraint chk_recipes_scope
        check (scope in ('global', 'family')),

    constraint chk_recipes_scope_family
        check (
            (scope = 'global' and family_id is null)
            or
            (scope = 'family' and family_id is not null)
        )
);

create index ix_recipes_family_id on recipes(family_id);
create index ix_recipes_scope on recipes(scope);

create table recipe_tags (
    recipe_id uuid not null references recipes(id) on delete cascade,
    tag_id uuid not null references tags(id) on delete cascade,
    primary key (recipe_id, tag_id)
);

create index ix_recipe_tags_tag_id on recipe_tags(tag_id);

create table recipe_ingredients (
    id uuid primary key default gen_random_uuid(),
    recipe_id uuid not null references recipes(id) on delete cascade,
    name_item_id uuid not null references name_items(id) on delete restrict,
    quantity numeric(12,3) not null,
    unit_id uuid references measurement_units(id) on delete restrict,
    note text,
    constraint chk_recipe_ingredients_quantity_positive
        check (quantity > 0)
);

create index ix_recipe_ingredients_recipe_id on recipe_ingredients(recipe_id);
create index ix_recipe_ingredients_name_item_id on recipe_ingredients(name_item_id);

create table recipe_steps (
    id uuid primary key default gen_random_uuid(),
    recipe_id uuid not null references recipes(id) on delete cascade,
    step_order integer not null,
    instruction_text text not null,
    timer_seconds integer,
    duration_seconds integer,
    audio_url text,
    audio_status text not null default 'not_generated',
    audio_duration_seconds integer,
    audio_generated_at timestamptz,
    audio_version integer not null default 1,

    constraint uq_recipe_steps_recipe_order
        unique (recipe_id, step_order),

    constraint chk_recipe_steps_timer_seconds
        check (timer_seconds is null or timer_seconds >= 0),

    constraint chk_recipe_steps_duration_seconds
        check (duration_seconds is null or duration_seconds >= 0),

    constraint chk_recipe_steps_audio_duration_seconds
        check (audio_duration_seconds is null or audio_duration_seconds >= 0),

    constraint chk_recipe_steps_audio_version
        check (audio_version >= 1),

    constraint chk_recipe_steps_audio_status
        check (audio_status in ('not_generated', 'queued', 'generated', 'failed'))
);

create index ix_recipe_steps_recipe_id on recipe_steps(recipe_id);

create table favorite_recipes (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references app_users(id) on delete cascade,
    recipe_id uuid not null references recipes(id) on delete cascade,
    created_at timestamptz not null default now(),
    constraint uq_favorite_recipes_user_recipe
        unique (user_id, recipe_id)
);

create index ix_favorite_recipes_user_id on favorite_recipes(user_id);
create index ix_favorite_recipes_recipe_id on favorite_recipes(recipe_id);

create table recipe_feedback (
    id uuid primary key default gen_random_uuid(),
    recipe_id uuid not null references recipes(id) on delete cascade,
    user_id uuid not null references app_users(id) on delete cascade,
    rating integer not null,
    comment text,
    created_at timestamptz not null default now(),
    constraint chk_recipe_feedback_rating
        check (rating between 1 and 5),
    constraint uq_recipe_feedback_user_recipe
        unique (user_id, recipe_id)
);

create index ix_recipe_feedback_recipe_id on recipe_feedback(recipe_id);

create table recipe_audio_feedback (
    id uuid primary key default gen_random_uuid(),
    recipe_id uuid not null references recipes(id) on delete cascade,
    user_id uuid not null references app_users(id) on delete cascade,
    rating integer not null,
    comment text,
    created_at timestamptz not null default now(),
    constraint chk_recipe_audio_feedback_rating
        check (rating between 1 and 5),
    constraint uq_recipe_audio_feedback_user_recipe
        unique (user_id, recipe_id)
);

create index ix_recipe_audio_feedback_recipe_id on recipe_audio_feedback(recipe_id);