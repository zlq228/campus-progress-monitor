-- Eligibility is independent of recruitment outcome: an unstarted wish is not a failure.
ALTER TABLE applications ADD COLUMN monitor_eligible INTEGER NOT NULL DEFAULT 1 CHECK (monitor_eligible IN (0, 1));
