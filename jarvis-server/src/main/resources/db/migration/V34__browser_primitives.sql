-- Phase 8 minimal browser primitives on paired browsers + widened native loop bounds.
INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds, default_always_ask)
VALUES
    ('28e3ee75-f379-4a8d-8cf7-000000000701', 'browser_snapshot', 'browser snapshot',
     'Capture bounded viewport interactive refs from an authorized paired browser tab.',
     '{"type":"object","properties":{"browser":{"type":"string","enum":["brave","chrome","edge"]}},"required":["browser"],"additionalProperties":false}',
     'LOW', TRUE, '["browser_snapshot"]', 20, TRUE),
    ('28e3ee75-f379-4a8d-8cf7-000000000702', 'browser_click', 'browser click',
     'Click an interactive element ref bound to a verified snapshot and document.',
     '{"type":"object","properties":{"browser":{"type":"string","enum":["brave","chrome","edge"]},"snapshot_id":{"type":"string","maxLength":64,"pattern":"^[A-Za-z0-9_-]{8,64}$"},"ref":{"type":"string","maxLength":16,"pattern":"^e[1-9][0-9]?$"}},"required":["browser","snapshot_id","ref"],"additionalProperties":false}',
     'MEDIUM', TRUE, '["browser_click"]', 20, TRUE),
    ('28e3ee75-f379-4a8d-8cf7-000000000703', 'browser_type', 'browser type',
     'Type non-sensitive text into an input ref bound to a verified snapshot and document.',
     '{"type":"object","properties":{"browser":{"type":"string","enum":["brave","chrome","edge"]},"snapshot_id":{"type":"string","maxLength":64,"pattern":"^[A-Za-z0-9_-]{8,64}$"},"ref":{"type":"string","maxLength":16,"pattern":"^e[1-9][0-9]?$"},"text":{"type":"string","maxLength":200}},"required":["browser","snapshot_id","ref","text"],"additionalProperties":false}',
     'MEDIUM', TRUE, '["browser_type"]', 20, TRUE),
    ('28e3ee75-f379-4a8d-8cf7-000000000704', 'browser_scroll', 'browser scroll',
     'Scroll the viewport of an authorized paired browser tab.',
     '{"type":"object","properties":{"browser":{"type":"string","enum":["brave","chrome","edge"]},"direction":{"type":"string","enum":["up","down","top","bottom"]}},"required":["browser","direction"],"additionalProperties":false}',
     'LOW', TRUE, '["browser_scroll"]', 20, TRUE);

DO $$
DECLARE
    constraint_name text;
BEGIN
    FOR constraint_name IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'loop_runs'::regclass
          AND contype = 'c'
          AND (pg_get_constraintdef(oid) LIKE '%model_requests%'
               OR pg_get_constraintdef(oid) LIKE '%tool_calls%')
    LOOP
        EXECUTE format('ALTER TABLE loop_runs DROP CONSTRAINT %I', constraint_name);
    END LOOP;
END $$;

ALTER TABLE loop_runs
    ADD CONSTRAINT loop_runs_model_requests_check CHECK (model_requests BETWEEN 0 AND 8),
    ADD CONSTRAINT loop_runs_tool_calls_check CHECK (tool_calls BETWEEN 0 AND 12);
