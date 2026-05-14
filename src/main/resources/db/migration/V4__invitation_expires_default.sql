alter table invitations
    alter column expires_at set default now() + interval '7 days';
