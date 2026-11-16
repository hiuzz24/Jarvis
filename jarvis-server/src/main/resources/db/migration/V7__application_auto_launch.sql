ALTER TABLE tool_permissions ADD COLUMN trusted_applications JSONB;
ALTER TABLE tool_requests ADD COLUMN application_snapshot JSONB;
UPDATE tools SET input_schema = '{"type":"object","properties":{"appKey":{"type":"string","enum":["notepad","chrome","vscode","intellij","calculator"]},"applicationId":{"type":"string","pattern":"^[a-f0-9]{64}$"},"fingerprint":{"type":"string","pattern":"^[a-f0-9]{64}$"}},"required":[],"oneOf":[{"required":["appKey"],"maxProperties":1},{"required":["applicationId","fingerprint"],"maxProperties":2}],"additionalProperties":false}'::jsonb WHERE code = 'open_application';
ALTER TABLE tool_permissions DROP CONSTRAINT tool_permissions_trusted_scope;
ALTER TABLE tool_permissions ADD CONSTRAINT tool_permissions_trusted_scope CHECK (
    (trusted_url IS NULL AND trusted_grant_id IS NULL AND trusted_applications IS NULL)
    OR (allowed AND trusted_grant_id IS NOT NULL AND (
        (trusted_url IS NOT NULL AND trusted_applications IS NULL)
        OR (trusted_url IS NULL AND trusted_applications IS NOT NULL AND jsonb_typeof(trusted_applications) = 'object')
    ))
);

CREATE FUNCTION jarvis_guard_application_snapshot() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.application_snapshot IS DISTINCT FROM OLD.application_snapshot THEN
        RAISE EXCEPTION 'Application snapshot is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER tool_request_application_snapshot_guard BEFORE UPDATE OF application_snapshot ON tool_requests
    FOR EACH ROW EXECUTE FUNCTION jarvis_guard_application_snapshot();
