-- Old development links contained raw tokens and are not accepted by the new flow.
update invitations set status = 'cancelled' where status = 'pending';
create table family_invite_tokens (
    token_hash varchar(64) primary key,
    inviter_id uuid not null references app_users(id) on delete cascade,
    inviter_version bigint not null,
    family_id uuid not null references families(id),
    email text not null,
    expires_at timestamptz not null,
    unique (family_id, email)
);
create index ix_family_invite_expiry on family_invite_tokens(expires_at);
