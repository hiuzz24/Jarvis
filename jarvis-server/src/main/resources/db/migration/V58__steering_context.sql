-- Steering and a continuation after a handoff have different authorization rules.
-- An opaque pin narrows the window scope. It never substitutes for a fresh snapshot or permit.
ALTER TABLE loop_runs
    ADD COLUMN superseded_id uuid REFERENCES loop_runs(request_id) ON DELETE SET NULL,
    ADD COLUMN window_anchor varchar(20),
    ADD CONSTRAINT loop_steering_predecessor CHECK (superseded_id IS NULL
        OR (superseded_id <> request_id AND resumed_from_id IS NULL)),
    ADD CONSTRAINT loop_window_anchor CHECK (window_anchor IS NULL OR window_anchor = 'acquire'
        OR window_anchor ~ '^win_[0-9a-f]{16}$');
CREATE INDEX loop_superseded_run ON loop_runs(superseded_id) WHERE superseded_id IS NOT NULL;
