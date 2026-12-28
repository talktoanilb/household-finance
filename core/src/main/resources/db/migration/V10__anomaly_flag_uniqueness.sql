-- Running anomaly detection again must not create the same flag twice, and a dismissed flag must not come back.
-- The row stays (with reviewed_at set), so the unique index keeps it from being re-created.
CREATE UNIQUE INDEX anomaly_flags_household_kind_txn_uidx
    ON anomaly_flags (household_id, kind, transaction_id)
    WHERE transaction_id IS NOT NULL;
