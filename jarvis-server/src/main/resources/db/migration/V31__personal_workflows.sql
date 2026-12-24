ALTER TABLE owner_memories DROP CONSTRAINT owner_memories_kind_check;
ALTER TABLE owner_memories ADD CONSTRAINT owner_memories_kind_check
 CHECK (kind IN ('PROJECT','HABIT','ADDRESS','NOTE','ALIAS','APP','PREFERENCE'));

CREATE TABLE owner_workflows (
 id uuid PRIMARY KEY,
 owner_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
 device_id uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
 name varchar(64) NOT NULL,
 command varchar(800) NOT NULL,
 trigger_kind varchar(16) NOT NULL CHECK(trigger_kind IN ('MANUAL','TIME','ONLINE','APP')),
 trigger_value varchar(64) NOT NULL DEFAULT '',
 enabled boolean NOT NULL DEFAULT true,
 updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX owner_workflows_names ON owner_workflows(owner_id,device_id,lower(name));
