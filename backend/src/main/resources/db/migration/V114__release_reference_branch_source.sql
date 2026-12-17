-- A DESCRIBES link may start at a branch or feature set instead of one release (TPF-352). It then stands
-- for the newest release of that branch that has reached minLifecycle, resolved on read; nothing is stored
-- about which release that is. No FK constraints, per coding_principles.md: a read skips a link whose
-- branch row is gone.

-- Exactly one source. Every row written before this migration has sourceRelease and no sourceBranch.
ALTER TABLE rearm.release_references ADD CONSTRAINT release_references_one_source CHECK (
    (record_data->>'sourceRelease' IS NULL) <> (record_data->>'sourceBranch' IS NULL));

-- A branch source is a DESCRIBES link with a lifecycle; a release source has no lifecycle.
ALTER TABLE rearm.release_references ADD CONSTRAINT release_references_branch_source CHECK (
    (record_data->>'sourceBranch' IS NULL AND record_data->>'minLifecycle' IS NULL)
    OR (record_data->>'sourceBranch' IS NOT NULL AND record_data->>'minLifecycle' IS NOT NULL
        AND record_data->>'type' = 'DESCRIBES'));

-- sourceRelease leaves the required keys: release_references_one_source says when it is required.
ALTER TABLE rearm.release_references DROP CONSTRAINT release_references_required_keys;
ALTER TABLE rearm.release_references ADD CONSTRAINT release_references_required_keys CHECK (
    record_data->>'org' IS NOT NULL AND record_data->>'type' IS NOT NULL
    AND record_data->>'status' IS NOT NULL
    AND record_data->>'sourceComponent' IS NOT NULL AND record_data->>'targetComponent' IS NOT NULL);

-- One live pin per source branch, type and target release.
CREATE UNIQUE INDEX release_references_live_branch_pin_key
    ON rearm.release_references
    ((record_data->>'sourceBranch'), (record_data->>'type'), (record_data->>'targetRelease'))
    WHERE record_data->>'status' = 'ACTIVE' AND record_data->>'targetRelease' IS NOT NULL
        AND record_data->>'sourceBranch' IS NOT NULL;

-- One live range per source branch, type and target component, whatever the range text or the lifecycle.
CREATE UNIQUE INDEX release_references_live_branch_range_key
    ON rearm.release_references
    ((record_data->>'sourceBranch'), (record_data->>'type'), (record_data->>'targetComponent'))
    WHERE record_data->>'status' = 'ACTIVE' AND record_data->>'targetRange' IS NOT NULL
        AND record_data->>'sourceBranch' IS NOT NULL;

-- The links of a source branch, live or archived, newest first.
CREATE INDEX release_references_source_branch_idx
    ON rearm.release_references
    ((record_data->>'sourceBranch'), (record_data->>'status'), created_date DESC)
    WHERE record_data->>'sourceBranch' IS NOT NULL;
