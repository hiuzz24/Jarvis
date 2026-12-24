-- Authenticated Owner preference. Default never enables physical input implicitly.
CREATE TABLE owner_desktop_preferences (
 owner_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
 mode varchar(16) NOT NULL DEFAULT 'BACKGROUND' CHECK(mode IN ('GUIDE','BACKGROUND','DRIVE')),
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
