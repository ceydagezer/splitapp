-- Profile, preferences and account features (email verification, password reset, Google sign-in).

-- Accounts created with Google have no password.
ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;

ALTER TABLE users
    -- Public handle shown to group members, stored lowercase. Optional until the user picks one.
    ADD COLUMN username             VARCHAR(30) UNIQUE,
    ADD COLUMN email_verified_at    TIMESTAMPTZ,
    -- Google Play UGC policy: users must accept the terms before creating content.
    ADD COLUMN terms_accepted_at    TIMESTAMPTZ,
    -- Google's stable account id ("sub" claim), never the email: emails can change.
    ADD COLUMN google_subject       VARCHAR(255) UNIQUE,
    ADD COLUMN locale               VARCHAR(10)  NOT NULL DEFAULT 'tr',
    ADD COLUMN time_zone            VARCHAR(64)  NOT NULL DEFAULT 'Europe/Istanbul',

    -- Avatar: a few choices the app draws from, not an uploaded photo (less personal data).
    ADD COLUMN avatar_skin          INTEGER      NOT NULL DEFAULT 0,
    ADD COLUMN avatar_hair          INTEGER      NOT NULL DEFAULT 0,
    ADD COLUMN avatar_hair_color    VARCHAR(7)   NOT NULL DEFAULT '#3B2F2A',
    ADD COLUMN avatar_outfit_color  VARCHAR(7)   NOT NULL DEFAULT '#4F6D7A',
    ADD COLUMN avatar_accessory     INTEGER      NOT NULL DEFAULT 0,

    -- Notification preferences (per category) and quiet hours in the user's time zone.
    ADD COLUMN notify_expenses      BOOLEAN      NOT NULL DEFAULT TRUE,
    ADD COLUMN notify_payments      BOOLEAN      NOT NULL DEFAULT TRUE,
    ADD COLUMN notify_tasks         BOOLEAN      NOT NULL DEFAULT TRUE,
    ADD COLUMN notify_shopping      BOOLEAN      NOT NULL DEFAULT TRUE,
    ADD COLUMN notify_invites       BOOLEAN      NOT NULL DEFAULT TRUE,
    ADD COLUMN quiet_hours_start    TIME,
    ADD COLUMN quiet_hours_end      TIME,

    -- Privacy: group members see the email only if the user allows it.
    ADD COLUMN show_email_to_groups BOOLEAN      NOT NULL DEFAULT FALSE;

-- Existing accounts registered before this migration accepted the terms implicitly by signing up.
UPDATE users SET terms_accepted_at = created_at WHERE terms_accepted_at IS NULL;

-- Single-use tokens sent by email (verify email, reset password). Only the SHA-256 hash is stored.
CREATE TABLE account_tokens (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    purpose     VARCHAR(30)  NOT NULL,
    token_hash  VARCHAR(64)  NOT NULL UNIQUE,
    expires_at  TIMESTAMPTZ  NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX account_tokens_user_purpose_idx ON account_tokens (user_id, purpose);
