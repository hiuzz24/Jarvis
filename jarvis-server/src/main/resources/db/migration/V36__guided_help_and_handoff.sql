-- Phase 5: Guided Help, bounded clarification cap, and PRIVATE/UAC WAITING_USER handoff states.
DO $$
DECLARE
    constraint_name text;
BEGIN
    FOR constraint_name IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'loop_runs'::regclass
          AND contype = 'c'
          AND pg_get_constraintdef(oid) LIKE '%state%'
    LOOP
        EXECUTE format('ALTER TABLE loop_runs DROP CONSTRAINT %I', constraint_name);
    END LOOP;
END $$;

ALTER TABLE loop_runs
    ADD CONSTRAINT loop_runs_state_check
        CHECK (state IN ('QUEUED','THINKING','VALIDATING','EXECUTING','WAITING_APPROVAL','WAITING_USER','GUIDED_HELP','COMPLETED','FAILED','CANCELLED','EXPIRED')),
    ADD COLUMN IF NOT EXISTS handoff_reason varchar(32)
        CHECK (handoff_reason IS NULL OR handoff_reason IN ('PRIVATE','WAITING_USER','UAC_SECURE_DESKTOP','CLARIFICATION','GUIDED_HELP','PERMISSION_DENIED','MISSING_CAPABILITY')),
    ADD COLUMN IF NOT EXISTS clarification_count integer NOT NULL DEFAULT 0
        CHECK (clarification_count BETWEEN 0 AND 2),
    ADD COLUMN IF NOT EXISTS resumed_from_id uuid REFERENCES loop_runs(request_id) ON DELETE SET NULL;

DROP INDEX IF EXISTS loop_active_idx;
CREATE INDEX loop_active_idx
    ON loop_runs(state, updated_at)
    WHERE state NOT IN ('GUIDED_HELP','COMPLETED','FAILED','CANCELLED','EXPIRED');

CREATE INDEX IF NOT EXISTS loop_waiting_user_idx
    ON loop_runs(owner_id, updated_at DESC)
    WHERE state = 'WAITING_USER';

DO $$
DECLARE
    constraint_name text;
BEGIN
    FOR constraint_name IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'ai_requests'::regclass
          AND contype = 'c'
          AND pg_get_constraintdef(oid) LIKE '%decision_type%'
    LOOP
        EXECUTE format('ALTER TABLE ai_requests DROP CONSTRAINT %I', constraint_name);
    END LOOP;
END $$;

ALTER TABLE ai_requests
    ADD CONSTRAINT ai_requests_decision_type_check
        CHECK (decision_type IN ('ACTION','CHAT','CLARIFICATION','NO_ACTION','GUIDED_HELP','HANDOFF'));
