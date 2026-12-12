alter table app_users add column deactivated_at timestamptz;
-- Stop on conflicting legacy owners rather than silently choosing or demoting one.
create unique index ux_memberships_single_owner on memberships(family_id) where role = 'owner';
create index ix_memberships_joined on memberships(family_id, joined_at, user_id);
