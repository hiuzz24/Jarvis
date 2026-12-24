-- Preserve all existing runs, per-minute and daily quotas, cancellation and the original deadline.
ALTER TABLE loop_runs
    DROP CONSTRAINT loop_runs_model_requests_check,
    DROP CONSTRAINT loop_runs_tool_calls_check,
    ADD CONSTRAINT loop_runs_model_requests_check CHECK (model_requests BETWEEN 0 AND 20),
    ADD CONSTRAINT loop_runs_tool_calls_check CHECK (tool_calls BETWEEN 0 AND 18);
