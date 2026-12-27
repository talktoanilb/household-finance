-- Vendor-to-category rules learned from the household's own corrections.
-- The built-in starter rules live in Java (StarterRules); only what the user taught the app is stored here.
CREATE TABLE category_rules (
    id            BIGSERIAL PRIMARY KEY,
    household_id  BIGINT      NOT NULL REFERENCES households (id) ON DELETE CASCADE,
    keyword       TEXT        NOT NULL CHECK (keyword = lower(keyword) AND length(keyword) BETWEEN 2 AND 60),
    category_code TEXT        NOT NULL REFERENCES categories (code),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (household_id, keyword)
);
