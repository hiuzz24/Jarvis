-- Defaults apply only when a device has no explicit tool_permissions row.
ALTER TABLE tools ADD COLUMN default_always_ask BOOLEAN NOT NULL DEFAULT FALSE;

INSERT INTO tools (id, code, name, description, input_schema, risk_level, enabled, required_permissions, timeout_seconds)
VALUES ('28e3ee75-f379-4a8d-8cf7-000000000501', 'nexa_control', 'NEXA Controls',
        'Confirm and run a NEXA app command on the selected device.',
        '{"type":"object","properties":{"action":{"type":"string","enum":["cancel_task","stop_speech","replay_reply","open_settings","open_memory","open_history","ambient","workspace","copy_reply"]}},"required":["action"],"additionalProperties":false}',
        'LOW', TRUE, '["nexa_control"]', 15);

UPDATE tools SET default_always_ask = TRUE WHERE code IN (
    'list_open_windows', 'focus_window', 'media_control', 'lock_screen', 'read_text_file',
    'write_clipboard', 'close_application', 'window_control', 'audio_control', 'display_control',
    'site_search', 'video_control', 'tab_titles', 'media_now_playing',
    'system_info', 'network_info', 'file_control', 'nexa_control'
);
