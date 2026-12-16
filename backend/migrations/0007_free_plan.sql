-- The free plan (src/free.ts): every device gets a key whose limit OpenRouter resets each Monday,
-- with no end date. It replaces the 7-day trial, which /v1/trial still gives to app versions before
-- 1.2.0. Nothing here identifies a person.

-- One row per device with a free key. Deleted with its key after 90 days without use, and 90 days
-- after the device subscribed; the app then simply asks for a new key.
CREATE TABLE free_plans (
  device_hash   TEXT PRIMARY KEY,      -- HMAC of ANDROID_ID, as in trials
  created_at    INTEGER NOT NULL,
  key_hash      TEXT,                  -- OpenRouter key hash; NULL once the device subscribed
  issued_at     INTEGER NOT NULL,      -- when the current key was issued
  allowance_usd REAL    NOT NULL,      -- per week
  limit_usd     REAL    NOT NULL,      -- the key's limit as last set: below allowance_usd when a reinstall
                                       -- got what was left of its week, until check_at
  check_at      INTEGER NOT NULL,      -- when the job next looks at the row: the Monday the limit goes back
                                       -- up, the end of 90 days without use, or the row's deletion
  converted_at  INTEGER                -- when the device subscribed; NULL again if it's back on the free plan
);
CREATE INDEX free_plans_due ON free_plans (check_at);
