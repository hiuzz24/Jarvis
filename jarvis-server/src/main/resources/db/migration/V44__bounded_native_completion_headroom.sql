-- Leave room for readback and final response after a normal multi-action UI turn.
-- Tool-call limit (12), deadline, context, daily/minute quotas and test cap stay intact.
ALTER TABLE loop_runs DROP CONSTRAINT loop_runs_model_requests_check;
ALTER TABLE loop_runs ADD CONSTRAINT loop_runs_model_requests_check CHECK (model_requests BETWEEN 0 AND 12);
