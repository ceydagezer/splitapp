-- Refresh tokens keep a user signed in on one device for a long time without storing the password.
-- We never store the token itself, only its SHA-256 hash: a leaked database can't be used to sign in.
--
-- family_id groups all tokens that came from one sign-in (each refresh replaces the token with a new one
-- in the same family). If an already-used token shows up again, someone copied it, so the whole family
-- is revoked.

CREATE TABLE refresh_tokens (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash  VARCHAR(64)  NOT NULL UNIQUE,
    family_id   UUID         NOT NULL,
    expires_at  TIMESTAMPTZ  NOT NULL,
    revoked_at  TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX refresh_tokens_user_id_idx ON refresh_tokens (user_id);
CREATE INDEX refresh_tokens_family_id_idx ON refresh_tokens (family_id);
