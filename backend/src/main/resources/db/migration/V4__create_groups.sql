-- Groups (a household, a trip, a couple...), their members and invitations.

CREATE TABLE groups (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name                VARCHAR(60)  NOT NULL,
    type                VARCHAR(20)  NOT NULL,
    -- ISO 4217 code; the default currency for the group's expenses.
    currency            VARCHAR(3)   NOT NULL DEFAULT 'TRY',
    members_can_invite  BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- A membership row is never deleted while the group exists: later, expenses point to members,
-- and a member who left (or deleted their account) must still appear in old records.
CREATE TABLE group_members (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id    BIGINT       NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    -- NULL after the user deleted their account (shown as "Deleted user").
    user_id     BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    role        VARCHAR(10)  NOT NULL,
    status      VARCHAR(10)  NOT NULL,
    joined_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    left_at     TIMESTAMPTZ,
    -- One membership row per user and group; leaving and re-joining reuses it.
    CONSTRAINT group_members_group_user_key UNIQUE (group_id, user_id)
);

CREATE INDEX group_members_user_idx ON group_members (user_id);
-- At most one owner per group, enforced by the database itself.
CREATE UNIQUE INDEX group_members_one_owner_idx ON group_members (group_id) WHERE role = 'OWNER' AND status = 'ACTIVE';

-- An invitation. Either a shareable code (link / QR) usable by anyone who has it,
-- or a direct invitation to one user (invitee_user_id set, single use).
CREATE TABLE group_invites (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id         BIGINT       NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    code             VARCHAR(16)  NOT NULL UNIQUE,
    created_by       BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    invitee_user_id  BIGINT       REFERENCES users (id) ON DELETE CASCADE,
    expires_at       TIMESTAMPTZ  NOT NULL,
    max_uses         INTEGER      NOT NULL,
    use_count        INTEGER      NOT NULL DEFAULT 0,
    revoked_at       TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT group_invites_uses_check CHECK (use_count >= 0 AND use_count <= max_uses)
);

CREATE INDEX group_invites_group_idx ON group_invites (group_id);
CREATE INDEX group_invites_invitee_idx ON group_invites (invitee_user_id);
