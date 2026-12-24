INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds)
VALUES
    ('28e3ee75-f379-4a8d-8cf7-000000000401', 'system_info', 'system info', 'Inspect bounded Windows metrics and processor use.', '{"type":"object","properties":{"action":{"type":"string","enum":["top_cpu","uptime","configuration","slow_check"]},"limit":{"type":"integer","minimum":1,"maximum":10}},"required":["action"],"additionalProperties":false}', 'LOW', TRUE, '["system_info"]', 15),
    ('28e3ee75-f379-4a8d-8cf7-000000000402', 'network_info', 'network info', 'Read network status, connected Wi-Fi name or private IPv4.', '{"type":"object","properties":{"action":{"type":"string","enum":["online","wifi","local_ip"]}},"required":["action"],"additionalProperties":false}', 'LOW', TRUE, '["network_info"]', 15),
    ('28e3ee75-f379-4a8d-8cf7-000000000403', 'file_control', 'file control', 'Open allowlisted documents and folders or inspect contents within an approved root.', '{"type":"object","properties":{"action":{"type":"string","enum":["open_folder","recent_download","open_document","folder_size"]},"root":{"type":"string","pattern":"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}"},"path":{"type":"string","format":"relative-path","maxLength":240}},"required":["action","root"],"additionalProperties":false}', 'MEDIUM', TRUE, '["file_control"]', 15);

-- Add fixed Settings actions without rewriting the applied V18 migration.
UPDATE tools SET input_schema = jsonb_set(input_schema, '{properties,action,enum}',
    (input_schema #> '{properties,action,enum}') || '["wifi_settings","bluetooth_settings","printer_settings","energy_settings"]'::jsonb)
WHERE code = 'display_control';

-- One normal turn and one control-only turn scoped to the captured active turn.
ALTER TABLE ai_requests ADD COLUMN nexa_target_id UUID, ADD COLUMN nexa_action VARCHAR(30),
    ADD COLUMN nexa_consumed_at TIMESTAMP WITH TIME ZONE;
DROP INDEX ai_requests_one_active_per_conversation;
CREATE UNIQUE INDEX ai_requests_one_active_per_conversation ON ai_requests(conversation_id)
    WHERE nexa_target_id IS NULL AND status IN ('QUEUED','RUNNING','WAITING_TOOL');
CREATE UNIQUE INDEX ai_requests_one_active_nexa_control ON ai_requests(conversation_id)
    WHERE nexa_target_id IS NOT NULL AND status IN ('QUEUED','RUNNING','WAITING_TOOL');
