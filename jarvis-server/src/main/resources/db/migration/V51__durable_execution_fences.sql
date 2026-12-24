-- Unacknowledged execution must remain fenced across disconnect and server restart.
CREATE TABLE device_execution_fences (
    request_id uuid PRIMARY KEY REFERENCES tool_requests(id),
    device_id uuid NOT NULL REFERENCES devices(id),
    connection_id uuid NOT NULL,
    marked_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX device_execution_fences_device_idx ON device_execution_fences(device_id);
-- Fail closed for pre-upgrade uncertain executions; no timer or reconnect releases these rows.
INSERT INTO device_execution_fences(request_id,device_id,connection_id)
SELECT r.id,r.device_id,e.connection_id FROM tool_requests r JOIN tool_executions e ON e.request_id=r.id
WHERE e.dispatched_at IS NOT NULL AND r.status IN ('RUNNING','UNCERTAIN')
ON CONFLICT DO NOTHING;
