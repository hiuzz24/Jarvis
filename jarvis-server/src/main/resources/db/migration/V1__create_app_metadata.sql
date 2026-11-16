CREATE TABLE app_metadata (
    metadata_key VARCHAR(100) PRIMARY KEY,
    metadata_value TEXT NOT NULL
);

INSERT INTO app_metadata (metadata_key, metadata_value)
VALUES ('schema_baseline', '1');
