-- Browser sessions for sign-in. Only a SHA-256 hash of the session token is stored, so a copy of this table cannot be
-- used to sign in. Passwords live in app_users.password_hash as PBKDF2 hashes ("pbkdf2$iterations$salt$hash").
CREATE TABLE auth_sessions (
    token_hash TEXT        PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES app_users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX auth_sessions_user_idx ON auth_sessions (user_id);
CREATE INDEX auth_sessions_expiry_idx ON auth_sessions (expires_at);
