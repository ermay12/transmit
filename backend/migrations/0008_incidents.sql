-- Incidents the app shows its users in a banner (src/incidents.ts), written by scripts/incident.mjs.
-- Nothing here is about a person. Ended ones are kept as a record.
CREATE TABLE incidents (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  title      TEXT    NOT NULL,       -- what's wrong, in a few words
  message    TEXT    NOT NULL,       -- what it means for the user, and what to do
  started_at INTEGER NOT NULL,       -- Unix ms
  updated_at INTEGER NOT NULL,       -- a newer one shows the banner again to people who dismissed it
  ended_at   INTEGER                 -- NULL while it's going on
);
