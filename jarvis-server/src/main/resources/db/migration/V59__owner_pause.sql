-- Preserve every previous handoff reason. A pause is a halted, non-terminal run.
ALTER TABLE loop_runs
    DROP CONSTRAINT loop_runs_handoff_reason_check,
    ADD CONSTRAINT loop_runs_handoff_reason_check
        CHECK (handoff_reason IS NULL OR handoff_reason IN ('PRIVATE','WAITING_USER','UAC_SECURE_DESKTOP',
            'CLARIFICATION','GUIDED_HELP','PERMISSION_DENIED','MISSING_CAPABILITY','OWNER_PAUSED')),
    ADD COLUMN continuation_root uuid REFERENCES loop_runs(request_id) ON DELETE SET NULL;
-- Only explicit continuation without a new message belongs to the same Stop lineage.
CREATE UNIQUE INDEX loop_single_continuation ON loop_runs(resumed_from_id) WHERE continuation_root IS NOT NULL;
