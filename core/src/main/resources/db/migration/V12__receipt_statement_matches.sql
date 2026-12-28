-- A receipt photo (or manual entry) and the bank line for the same purchase are one expense, not two.
-- The statement line stays the record of the money; the receipt row is kept for its detail and points at the line
-- through transactions.matched_to_id, so totals and checks can skip it.
ALTER TABLE transactions
    ADD COLUMN matched_to_id BIGINT REFERENCES transactions (id) ON DELETE SET NULL;

CREATE TABLE transaction_matches (
    id                       BIGSERIAL PRIMARY KEY,
    household_id             BIGINT      NOT NULL REFERENCES households (id) ON DELETE CASCADE,
    receipt_transaction_id   BIGINT      NOT NULL REFERENCES transactions (id) ON DELETE CASCADE,
    statement_transaction_id BIGINT      NOT NULL REFERENCES transactions (id) ON DELETE CASCADE,
    status                   TEXT        NOT NULL DEFAULT 'PROPOSED' CHECK (status IN ('PROPOSED', 'CONFIRMED', 'REJECTED')),
    reason                   TEXT        NOT NULL,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    decided_at               TIMESTAMPTZ,
    decided_by_user_id       BIGINT      REFERENCES app_users (id) ON DELETE SET NULL,
    CHECK (receipt_transaction_id <> statement_transaction_id),
    UNIQUE (receipt_transaction_id, statement_transaction_id)
);
-- Each receipt and each bank line can be in at most one open or confirmed pairing.
CREATE UNIQUE INDEX transaction_matches_receipt_active_uidx
    ON transaction_matches (receipt_transaction_id) WHERE status IN ('PROPOSED', 'CONFIRMED');
CREATE UNIQUE INDEX transaction_matches_statement_active_uidx
    ON transaction_matches (statement_transaction_id) WHERE status IN ('PROPOSED', 'CONFIRMED');
CREATE INDEX transaction_matches_household_idx ON transaction_matches (household_id, status);
