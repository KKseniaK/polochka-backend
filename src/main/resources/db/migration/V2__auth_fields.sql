alter table app_users
    add column if not exists display_name text;

alter table app_users
    add column if not exists password_hash text;

alter table app_users
    alter column password_hash set not null;
