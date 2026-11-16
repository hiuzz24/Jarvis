ALTER TABLE tool_permissions
    ADD COLUMN trusted_url VARCHAR(200),
    ADD COLUMN trusted_grant_id UUID,
    ADD CONSTRAINT tool_permissions_trusted_scope CHECK (
        (trusted_url IS NULL AND trusted_grant_id IS NULL)
        OR (allowed AND trusted_url IS NOT NULL AND trusted_grant_id IS NOT NULL)
    );

ALTER TABLE tool_requests ADD COLUMN trusted_grant_id UUID;

CREATE FUNCTION jarvis_guard_trusted_grant() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.trusted_grant_id IS DISTINCT FROM OLD.trusted_grant_id THEN
        RAISE EXCEPTION 'Tool request trusted grant is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER tool_request_trusted_grant_guard BEFORE UPDATE OF trusted_grant_id ON tool_requests
    FOR EACH ROW EXECUTE FUNCTION jarvis_guard_trusted_grant();
