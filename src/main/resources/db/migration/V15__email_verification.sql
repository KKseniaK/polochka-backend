alter table app_users add column email_verified_at timestamptz;
alter table app_users add column credential_version bigint not null default 0;
create table email_verification_tokens (
    token_hash varchar(64) primary key,
    user_id uuid not null references app_users(id) on delete cascade unique,
    email text not null,
    credential_version bigint not null,
    created_at timestamptz not null,
    expires_at timestamptz not null,
    constraint email_verification_expiry check (expires_at > created_at)
);
create index ix_email_verification_expiry on email_verification_tokens(expires_at);
