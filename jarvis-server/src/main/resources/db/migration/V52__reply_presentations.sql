CREATE TABLE reply_presentations (
 request_id uuid PRIMARY KEY REFERENCES ai_requests(id) ON DELETE CASCADE,
 brief text NOT NULL CHECK (char_length(brief) BETWEEN 1 AND 240),
 reply_sha256 varchar(64) NOT NULL CHECK (reply_sha256 ~ '^[0-9a-f]{64}$')
);
