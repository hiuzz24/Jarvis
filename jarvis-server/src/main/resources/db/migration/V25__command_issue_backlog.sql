ALTER TABLE ai_requests
    ADD COLUMN failure_diagnostic varchar(140),
    ADD COLUMN failure_tools varchar(500) NOT NULL DEFAULT '',
    ADD COLUMN prompt_digest varchar(64),
    ADD COLUMN catalog_digest varchar(64),
    ADD COLUMN decision_type varchar(16) CHECK (decision_type IN ('ACTION','CHAT','CLARIFICATION','NO_ACTION')),
    ADD COLUMN owner_reported_failure boolean NOT NULL DEFAULT false,
    ADD COLUMN issue_reviewed_at timestamptz;
-- Existing outcomes remain authoritative; do not duplicate history or infer old intent.
