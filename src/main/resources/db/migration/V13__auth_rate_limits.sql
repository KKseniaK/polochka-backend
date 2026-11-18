create table auth_rate_limits (
    bucket_hash varchar(64) primary key,
    attempts integer not null check (attempts >= 0),
    expires_at timestamptz not null
);
create index ix_auth_rate_limits_expires_at on auth_rate_limits(expires_at);
