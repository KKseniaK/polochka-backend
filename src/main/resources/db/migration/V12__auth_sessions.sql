create table auth_sessions (
    token_hash varchar(64) primary key,
    user_id uuid not null references app_users(id) on delete cascade,
    created_at timestamptz not null,
    expires_at timestamptz not null,
    constraint auth_sessions_expiry_after_creation check (expires_at > created_at)
);

create index ix_auth_sessions_user_id on auth_sessions(user_id);
create index ix_auth_sessions_expires_at on auth_sessions(expires_at);
