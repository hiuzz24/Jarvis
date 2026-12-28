-- Only an authenticated continuation of the specific paused run can carry an Owner choice.
ALTER TABLE loop_runs
    DROP CONSTRAINT loop_runs_handoff_reason_check,
    ADD CONSTRAINT loop_runs_handoff_reason_check CHECK (handoff_reason IS NULL OR handoff_reason IN
        ('PRIVATE','WAITING_USER','UAC_SECURE_DESKTOP','CLARIFICATION','GUIDED_HELP','PERMISSION_DENIED',
         'MISSING_CAPABILITY','OWNER_PAUSED','WINDOW_SCOPE_CHOICE')),
    ADD COLUMN window_decision varchar(5),
    ADD CONSTRAINT loop_valid_window_decision CHECK (window_decision IS NULL OR
        (window_decision='ALLOW' AND window_anchor IS NULL) OR
        (window_decision='KEEP' AND window_anchor IS NOT NULL));
