-- Detected subscriptions are matched to spending by a normalized vendor name, so detection can be run again and
-- update the same row instead of adding a new one. canceled_on is the date the user said they cancelled; a charge
-- after that date is flagged.
ALTER TABLE subscriptions
    ADD COLUMN vendor_key     TEXT,
    ADD COLUMN last_charge_on DATE,
    ADD COLUMN canceled_on    DATE;

CREATE UNIQUE INDEX subscriptions_household_vendor_key_uidx
    ON subscriptions (household_id, vendor_key)
    WHERE vendor_key IS NOT NULL;
