-- Links between releases that change neither release (TPF-306).
-- DESCRIBES: the source release (a document) describes the target. DERIVED_FROM: the source
-- release was derived from the target release. The target is one release (a pin) or a vers
-- range over the release versions of the target component, stored as written and evaluated
-- on read. A link is archived, never deleted. No FK constraints, per coding_principles.md:
-- a read skips a link whose release or component row is gone.
CREATE TABLE rearm.release_references (
    uuid UUID PRIMARY KEY,
    revision INTEGER NOT NULL DEFAULT 0,
    schema_version INTEGER NOT NULL DEFAULT 0,
    created_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    last_updated_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    record_data JSONB NOT NULL,
    CONSTRAINT release_references_required_keys CHECK (
        record_data->>'org' IS NOT NULL AND record_data->>'type' IS NOT NULL
        AND record_data->>'status' IS NOT NULL AND record_data->>'sourceRelease' IS NOT NULL
        AND record_data->>'sourceComponent' IS NOT NULL AND record_data->>'targetComponent' IS NOT NULL),
    CONSTRAINT release_references_one_target CHECK (
        (record_data->>'targetRelease' IS NULL) <> (record_data->>'targetRange' IS NULL))
);

-- One live pin per source release, type and target release.
CREATE UNIQUE INDEX release_references_live_pin_key
    ON rearm.release_references
    ((record_data->>'sourceRelease'), (record_data->>'type'), (record_data->>'targetRelease'))
    WHERE record_data->>'status' = 'ACTIVE' AND record_data->>'targetRelease' IS NOT NULL;

-- One live range per source release, type and target component, whatever the range text.
CREATE UNIQUE INDEX release_references_live_range_key
    ON rearm.release_references
    ((record_data->>'sourceRelease'), (record_data->>'type'), (record_data->>'targetComponent'))
    WHERE record_data->>'status' = 'ACTIVE' AND record_data->>'targetRange' IS NOT NULL;

-- The links of a source release, live or archived, newest first.
CREATE INDEX release_references_source_idx
    ON rearm.release_references
    ((record_data->>'sourceRelease'), (record_data->>'status'), created_date DESC);

-- The live links that pin a target release, by type.
CREATE INDEX release_references_target_release_idx
    ON rearm.release_references ((record_data->>'targetRelease'), (record_data->>'type'))
    WHERE record_data->>'status' = 'ACTIVE' AND record_data->>'targetRelease' IS NOT NULL;

-- The live range links of a target component, by type: read on every "described by" of a release.
CREATE INDEX release_references_target_range_idx
    ON rearm.release_references ((record_data->>'targetComponent'), (record_data->>'type'))
    WHERE record_data->>'status' = 'ACTIVE' AND record_data->>'targetRange' IS NOT NULL;

-- The live links of a target component by type, pins and ranges, newest first (paged).
CREATE INDEX release_references_target_component_idx
    ON rearm.release_references
    ((record_data->>'targetComponent'), (record_data->>'type'), created_date DESC)
    WHERE record_data->>'status' = 'ACTIVE';
