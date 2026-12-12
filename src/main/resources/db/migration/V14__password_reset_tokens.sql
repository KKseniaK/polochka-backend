create table password_reset_tokens (
    token_hash varchar(64) primary key,
    user_id uuid not null references app_users(id) on delete cascade,
    created_at timestamptz not null,
    expires_at timestamptz not null,
    constraint password_reset_expiry check (expires_at > created_at),
    constraint password_reset_one_per_user unique (user_id)
);
create index ix_password_reset_expiry on password_reset_tokens(expires_at);
