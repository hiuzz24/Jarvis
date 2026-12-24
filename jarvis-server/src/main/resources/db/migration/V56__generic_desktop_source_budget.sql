-- SOURCE-only desktop-agent budget alignment. Campaign ledger and provider quota are independent.
ALTER TABLE loop_runs
 DROP CONSTRAINT loop_runs_model_requests_check,
 DROP CONSTRAINT loop_runs_tool_calls_check,
 ADD CONSTRAINT loop_runs_model_requests_check CHECK (model_requests BETWEEN 0 AND 128),
 ADD CONSTRAINT loop_runs_tool_calls_check CHECK (tool_calls BETWEEN 0 AND 512);
-- Existing run deadlines remain immutable; longer new tasks may continue from checkpoints.
ALTER TABLE loop_runs ALTER COLUMN deadline SET DEFAULT clock_timestamp()+interval '15 minutes';

UPDATE tools SET input_schema='{"type":"object","properties":{"binding_id":{"type":"string","maxLength":24,"pattern":"^win_[0-9a-f]{16}$"},"snapshot_id":{"type":"string","maxLength":24,"pattern":"^uia_[0-9a-f]{16}$"},"ref":{"type":"string","maxLength":8,"pattern":"^u[1-9][0-9]{0,5}$"},"action":{"type":"string","enum":["click","double_click","right_click","hover","type","type_and_submit","hotkey","scroll","drag"]},"effect_class":{"type":"string","enum":["LOCAL_UI","SUBMIT_OR_WRITE"]},"text":{"type":"string","maxLength":262144},"permit_id":{"type":"string","maxLength":36,"pattern":"^inp_[0-9a-f]{32}$"},"execution_mode":{"type":"string","enum":["GUIDE","BACKGROUND","DRIVE"]},"input_policy":{"type":"string","enum":["ROUTINE","REVIEW"]},"expected_direction":{"type":"string","enum":["increase","decrease"]},"x":{"type":"integer","minimum":-1000000,"maximum":1000000},"y":{"type":"integer","minimum":-1000000,"maximum":1000000},"x2":{"type":"integer","minimum":-1000000,"maximum":1000000},"y2":{"type":"integer","minimum":-1000000,"maximum":1000000},"steps":{"type":"integer","minimum":1,"maximum":10000},"consequence":{"type":"string","enum":["NONE","DESTRUCTIVE","FINANCIAL","EXTERNAL_DISCLOSURE","SENSITIVE_TRANSFER","DANGEROUS_SYSTEM"]}},"required":["binding_id","snapshot_id","ref","action","effect_class","text"],"additionalProperties":false}'::jsonb WHERE code='window_input_action';

UPDATE tools SET input_schema='{"type":"object","properties":{"app":{"type":"string","maxLength":60},"offset":{"type":"integer","minimum":0,"maximum":1000000},"limit":{"type":"integer","minimum":1,"maximum":4096}},"required":["app"],"additionalProperties":false}'::jsonb WHERE code='uia_snapshot';

UPDATE tools SET description='Generic observed desktop input with refs or image coordinates and interruptible typing and gestures.' WHERE code='window_input_action';
