-- FDA premarket workflow (2026-11-FDA-WORKFLOW board). One net-schema migration, written as the final schema the
-- board's chain arrived at: submission acts and drafts, the release SBOM and VEX identities, hash justifications,
-- bulk support acts, component descriptions and their rules, and the conversions of the data stored before it.
-- No foreign keys (repo convention) and no triggers: the tables called insert-only here are insert-only in the backend
-- (its repositories offer no update and no delete, and its entities are never updated); the database does not enforce
-- it. Rerunnable: IF NOT EXISTS, IF EXISTS, and conversions that only touch rows still in the old form.
--
-- Order: new tables, then the changes to existing tables, and the conversions last.

-- 1. Submission acts: the append-only record of every submission act. A draft-scoped act carries draft (submission is
-- null until the first version exists); an act on a version carries submission. Only a USER act names a person
-- (actor); a SYSTEM or MIGRATION act never does. A discarded draft's acts outlive the draft row.
CREATE TABLE IF NOT EXISTS rearm.submission_acts (
    uuid UUID PRIMARY KEY,
    org UUID NOT NULL,
    submission UUID NULL,
    draft UUID NULL,
    release UUID NOT NULL,
    version INTEGER NULL,
    kind TEXT NOT NULL,
    actor UUID NULL,
    cause TEXT NOT NULL,
    caused_by UUID NULL,
    acted_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    schema_version INTEGER NOT NULL DEFAULT 0,
    record_data JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT submission_acts_target CHECK (submission IS NOT NULL OR draft IS NOT NULL),
    CONSTRAINT submission_acts_actor CHECK ((cause = 'USER') = (actor IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS submission_acts_submission ON rearm.submission_acts (submission);
CREATE INDEX IF NOT EXISTS submission_acts_draft ON rearm.submission_acts (draft);
CREATE INDEX IF NOT EXISTS submission_acts_release ON rearm.submission_acts (release);

-- One mutable working copy per release and kind.
CREATE TABLE IF NOT EXISTS rearm.submission_drafts (
    uuid UUID PRIMARY KEY,
    org UUID NOT NULL,
    release UUID NOT NULL,
    component UUID NOT NULL,
    kind TEXT NOT NULL,
    submission UUID NULL,
    state TEXT NOT NULL,
    revision INTEGER NOT NULL DEFAULT 0,
    schema_version INTEGER NOT NULL DEFAULT 0,
    created_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    last_updated_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    record_data JSONB NOT NULL,
    CONSTRAINT submission_drafts_release_kind UNIQUE (release, kind)
);
CREATE INDEX IF NOT EXISTS submission_drafts_org ON rearm.submission_drafts (org);

-- 2. The release SBOM identity: one head per (release, SBOM profile name) whose uuid is the CycloneDX serialNumber, and
-- one immutable row per content change of it. The package pins (serial, version, sha256, artifact) of a version row;
-- TEA publishes the same artifact row.
CREATE TABLE IF NOT EXISTS rearm.release_sboms (
    uuid UUID PRIMARY KEY,
    org UUID NOT NULL,
    release UUID NOT NULL,
    profile_name TEXT NOT NULL,
    artifact UUID NOT NULL,
    latest_version INTEGER NOT NULL,
    created_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    last_updated_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    schema_version INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT release_sboms_release_profile UNIQUE (release, profile_name)
);

CREATE TABLE IF NOT EXISTS rearm.release_sbom_versions (
    uuid UUID NOT NULL,
    version INTEGER NOT NULL,
    org UUID NOT NULL,
    release UUID NOT NULL,
    profile_name TEXT NOT NULL,
    artifact UUID NOT NULL,
    sha256 TEXT NOT NULL,
    content_digest TEXT NOT NULL,
    created_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    created_by UUID,
    schema_version INTEGER NOT NULL DEFAULT 0,
    record_data JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT release_sbom_versions_pk PRIMARY KEY (uuid, version)
);

-- 3. Hash justifications, the current state: one row per identity head (release_sboms.uuid). Mutable; revision moves on
-- every write. org and release are copied from the head at the first write so the row reads alone; the head stays the
-- authority at every write.
CREATE TABLE IF NOT EXISTS rearm.release_sbom_justifications (
    release_sbom UUID PRIMARY KEY,
    org UUID NOT NULL,
    release UUID NOT NULL,
    revision INTEGER NOT NULL DEFAULT 0,
    created_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    last_updated_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    schema_version INTEGER NOT NULL DEFAULT 0,
    record_data JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT release_sbom_justifications_record_object CHECK (jsonb_typeof(record_data) = 'object')
);

-- One row per justification write: the after-image. Insert-only.
CREATE TABLE IF NOT EXISTS rearm.release_sbom_justification_audit (
    uuid UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    release_sbom UUID NOT NULL,
    org UUID NOT NULL,
    revision INTEGER NOT NULL,
    record_data JSONB NOT NULL,
    asserted_by UUID,
    asserted_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    reason TEXT,
    bulk_act UUID
);
CREATE INDEX IF NOT EXISTS release_sbom_justification_audit_head
    ON rearm.release_sbom_justification_audit (release_sbom, asserted_date);

-- 4. The receipt of one bulk support call, recorded once after its loop. uuid is minted by the server before the loop;
-- every SupportData.bulkAct and JustifiedUnknown.bulkAct the call wrote names it, and a selector sweep's per-row audit
-- rows carry it as batch_id. Insert-only.
CREATE TABLE IF NOT EXISTS rearm.support_bulk_acts (
    uuid UUID PRIMARY KEY,
    org UUID NOT NULL,
    kind TEXT NOT NULL,
    release UUID,
    release_sbom UUID,
    selector JSONB NOT NULL,
    matched_count INTEGER NOT NULL,
    applied_count INTEGER NOT NULL,
    list_hash TEXT NOT NULL,
    asserted_by UUID,
    asserted_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    record_data JSONB NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX IF NOT EXISTS support_bulk_acts_org ON rearm.support_bulk_acts (org, asserted_date);

-- 5. The living VEX identity: one head per (release, SBOM profile name) whose uuid is the CycloneDX serialNumber of the
-- TEA VEX, and one immutable row per content change of it, naming the release SBOM version it describes.
CREATE TABLE IF NOT EXISTS rearm.release_vexes (
    uuid UUID PRIMARY KEY,
    org UUID NOT NULL,
    release UUID NOT NULL,
    profile_name TEXT NOT NULL,
    artifact UUID NOT NULL,
    latest_version INTEGER NOT NULL,
    created_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    last_updated_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    schema_version INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT release_vexes_release_profile UNIQUE (release, profile_name)
);

CREATE TABLE IF NOT EXISTS rearm.release_vex_versions (
    uuid UUID NOT NULL,
    version INTEGER NOT NULL,
    org UUID NOT NULL,
    release UUID NOT NULL,
    profile_name TEXT NOT NULL,
    artifact UUID NOT NULL,
    sha256 TEXT NOT NULL,
    content_digest TEXT NOT NULL,
    sbom_serial UUID NOT NULL,
    sbom_version INTEGER NOT NULL,
    created_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    created_by UUID,
    schema_version INTEGER NOT NULL DEFAULT 0,
    record_data JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT release_vex_versions_pk PRIMARY KEY (uuid, version)
);

-- 6. Supplier, licence and vendored description of a component key: one row per (org, key, provenance), MANUAL or RULE,
-- the current state. Mutable; revision moves on every change and is monotonic per key across the row's lifetimes: a
-- created row starts at the audit's largest revision.
CREATE TABLE IF NOT EXISTS rearm.sbom_component_overlays (
    uuid UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    org UUID NOT NULL,
    canonical_purl TEXT NOT NULL,
    kind TEXT NOT NULL,
    provenance TEXT NOT NULL DEFAULT 'MANUAL',
    revision INTEGER NOT NULL DEFAULT 0,
    created_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    last_updated_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    schema_version INTEGER NOT NULL DEFAULT 0,
    record_data JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT sbom_component_overlays_key UNIQUE (org, canonical_purl, provenance),
    CONSTRAINT sbom_component_overlays_record_object CHECK (jsonb_typeof(record_data) = 'object')
);
CREATE INDEX IF NOT EXISTS sbom_component_overlays_org_provenance ON rearm.sbom_component_overlays (org, provenance);

-- One row per overlay write: the after-image. Insert-only. removed marks the row of a removed description; provenance
-- says which of the key's rows the write was of.
CREATE TABLE IF NOT EXISTS rearm.sbom_component_overlay_audit (
    uuid UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    overlay UUID NOT NULL,
    org UUID NOT NULL,
    canonical_purl TEXT NOT NULL,
    kind TEXT NOT NULL,
    revision INTEGER NOT NULL,
    record_data JSONB NOT NULL,
    asserted_by UUID,
    asserted_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    reason TEXT,
    bulk_act UUID,
    removed BOOLEAN NOT NULL DEFAULT false,
    provenance TEXT NOT NULL DEFAULT 'MANUAL'
);
CREATE INDEX IF NOT EXISTS sbom_component_overlay_audit_key
    ON rearm.sbom_component_overlay_audit (org, canonical_purl, asserted_date);

-- 7. Overlay rules: an organization states a supplier once, by purl type, namespace or name; the rule pass writes it as
-- one RULE row per matching component key. One row per rule; never deleted, so a rule's uuid and version stay
-- resolvable for every row naming them. version moves on every save, status changes included; applied_version is the
-- version the last finished pass applied, so applied_version < version is a pending rule.
CREATE TABLE IF NOT EXISTS rearm.sbom_overlay_rules (
    uuid UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    org UUID NOT NULL,
    name TEXT NOT NULL,
    field TEXT NOT NULL,
    status TEXT NOT NULL,
    version INTEGER NOT NULL DEFAULT 1,
    applied_version INTEGER NOT NULL DEFAULT 0,
    priority INTEGER NOT NULL DEFAULT 0,
    matcher JSONB NOT NULL,
    value_spec JSONB NOT NULL,
    created_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    last_updated_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    value_changed_date TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    created_by UUID,
    last_updated_by UUID,
    CONSTRAINT sbom_overlay_rules_name UNIQUE (org, name),
    CONSTRAINT sbom_overlay_rules_matcher_object CHECK (jsonb_typeof(matcher) = 'object'),
    CONSTRAINT sbom_overlay_rules_value_object CHECK (jsonb_typeof(value_spec) = 'object')
);
CREATE INDEX IF NOT EXISTS sbom_overlay_rules_org_status ON rearm.sbom_overlay_rules (org, status);

-- 8. The package retention guard reads the download-log rows of one organisation that name a package head
-- (SubmissionVersionRepository.retentionLogRows) under the organisation's retention lock. A partial expression index
-- keeps that read off a sequential scan of every download row.
CREATE INDEX IF NOT EXISTS download_logs_submission_idx ON rearm.download_logs ((record_data->>'org'))
    WHERE record_data->'downloadConfig'->>'submissionUuid' IS NOT NULL;

-- 9. No triggers. V97 put one on submission_versions; it goes, so that one rule holds for every record table: the
-- backend only inserts, and the database does not enforce it. Before the conversion, because the backend writes a
-- version before its head.
DROP TRIGGER IF EXISTS submission_versions_immutable ON rearm.submission_versions;
DROP FUNCTION IF EXISTS rearm.submission_versions_immutable();

-- 10. Conversion of the package data stored before this migration. revision, last_updated_date, submission_versions and
-- rearm.audit are not touched.
--
-- rearm.submissions (a record written by the new build always has the key legacyState, so WITHDRAWN, which is a state
-- again, is never mistaken for the old one):
--   state ACTIVE -> FINAL, WITHDRAWN -> CANCELLED, in the column and in record_data; record_data.legacyState = the old
--   value; one submission_acts row MIGRATED (cause MIGRATION, no actor) with fromState, toState, latestVersion,
--   beforeHash, afterHash and, for WITHDRAWN, withdrawnDate, withdrawnBy, withdrawReason (they also stay in the head).
-- rearm.notification_outbox_events of the two submission event types:
--   state ACTIVE -> FINAL, WITHDRAWN -> CANCELLED; act CREATED, RESUBMITTED -> FINALIZE, WITHDRAWN -> CANCEL.
-- rearm.package_settings:
--   enabled true -> state ENABLED, false, null or absent -> state DISABLED; a FOLLOW_PERSPECTIVE row loses enabled and
--   gets no state.
-- rearm.sbom_profiles that carry a recipe (dependencyDepth set):
--   componentScope = RUNTIME_ONLY when optionalDependencies is EXCLUDE, else ALL; excludedScope, personalData and
--   localPaths = EXCLUDE. optionalDependencies stays.
--
-- The hashes are sha256 over the UTF-8 of uuid::text || state || latest_version::text || record_data::text (PostgreSQL's
-- canonical jsonb text), so they can be recomputed. For a MIGRATED act over head :s:
--   afterHash (valid while no later act has saved the head):
--     SELECT encode(sha256(convert_to(uuid::text || state || latest_version::text || record_data::text,
--            'UTF8')), 'hex') FROM rearm.submissions WHERE uuid = :s;
--   beforeHash (the row before this migration rebuilt from legacyState):
--     SELECT encode(sha256(convert_to(uuid::text || (record_data->>'legacyState') || latest_version::text
--            || ((record_data - 'legacyState') || jsonb_build_object('state', record_data->>'legacyState'))::text,
--            'UTF8')), 'hex') FROM rearm.submissions WHERE uuid = :s;
--
-- The counts are RAISE NOTICE lines; the deploy log carries each as `migration V107 notice: <text>` (logger
-- io.reliza.common.MigrationNoticeLogger) and as Flyway's `DB: <text>` (logger
-- org.flywaydb.core.internal.sqlscript.DefaultSqlScriptExecutor), both at INFO. Lines carry counts and row uuids only.
-- The subscriptions line is a RAISE WARNING when it lists any, because an operator must then act.
--
-- For an operator: package notifications now name the act FINALIZE, CANCEL or WITHDRAW and the state FINAL, SENT,
-- AMENDED, SUPERSEDED, WITHDRAWN or CANCELLED. A subscription filter that waits for an old value no longer fires, and one
-- that excludes an old value now matches: rewrite each subscription the last line lists, and any rule of your own in
-- a webhook receiver or a Sentinel workspace that reads them.
DO $$
DECLARE
    final_count BIGINT;
    cancelled_count BIGINT;
    payload_count BIGINT;
    settings_count BIGINT;
    follow_count BIGINT;
    profile_count BIGINT;
    found_count BIGINT;
    found_uuids TEXT;
BEGIN
    WITH before AS (
        SELECT uuid, state AS old_state,
               encode(sha256(convert_to(uuid::text || state || latest_version::text || record_data::text, 'UTF8')), 'hex') AS before_hash
        FROM rearm.submissions WHERE state IN ('ACTIVE', 'WITHDRAWN') AND NOT (record_data ? 'legacyState')
    ), moved AS (
        UPDATE rearm.submissions s
           SET state = CASE b.old_state WHEN 'ACTIVE' THEN 'FINAL' ELSE 'CANCELLED' END,
               record_data = s.record_data
                   || jsonb_build_object('state', CASE b.old_state WHEN 'ACTIVE' THEN 'FINAL' ELSE 'CANCELLED' END,
                                         'legacyState', b.old_state)
          FROM before b WHERE s.uuid = b.uuid
        RETURNING s.uuid, s.org, s.release, s.latest_version, b.old_state, s.state AS new_state, b.before_hash, s.record_data,
               encode(sha256(convert_to(s.uuid::text || s.state || s.latest_version::text || s.record_data::text, 'UTF8')), 'hex') AS after_hash
    ), acts AS (
        INSERT INTO rearm.submission_acts (uuid, org, submission, release, version, kind, actor, cause, caused_by, acted_at, record_data)
        SELECT gen_random_uuid(), org, uuid, release, latest_version, 'MIGRATED', NULL, 'MIGRATION', NULL, now(),
               jsonb_build_object('fromState', old_state, 'toState', new_state, 'latestVersion', latest_version,
                                  'beforeHash', before_hash, 'afterHash', after_hash)
               || CASE WHEN old_state = 'WITHDRAWN'
                       THEN jsonb_build_object('withdrawnDate', record_data->'withdrawnDate', 'withdrawnBy', record_data->'withdrawnBy',
                                               'withdrawReason', record_data->'withdrawReason')
                       ELSE '{}'::jsonb END
        FROM moved
        RETURNING record_data->>'toState' AS to_state
    )
    SELECT count(*) FILTER (WHERE to_state = 'FINAL'), count(*) FILTER (WHERE to_state = 'CANCELLED')
      INTO final_count, cancelled_count FROM acts;

    UPDATE rearm.notification_outbox_events
       SET record_data = record_data
           || CASE record_data->>'state' WHEN 'ACTIVE' THEN '{"state": "FINAL"}'::jsonb
                                         WHEN 'WITHDRAWN' THEN '{"state": "CANCELLED"}'::jsonb ELSE '{}'::jsonb END
           || CASE record_data->>'act' WHEN 'CREATED' THEN '{"act": "FINALIZE"}'::jsonb
                                       WHEN 'RESUBMITTED' THEN '{"act": "FINALIZE"}'::jsonb
                                       WHEN 'WITHDRAWN' THEN '{"act": "CANCEL"}'::jsonb ELSE '{}'::jsonb END
     WHERE event_type IN ('RELEASE_SUBMISSION_CREATED', 'RELEASE_SUBMISSION_WITHDRAWN')
       AND jsonb_typeof(record_data) = 'object'
       AND coalesce(record_data->>'act', '') NOT IN ('FINALIZE', 'CANCEL', 'WITHDRAW')
       AND (record_data->>'state' IN ('ACTIVE', 'WITHDRAWN') OR record_data->>'act' IN ('CREATED', 'RESUBMITTED', 'WITHDRAWN'));
    GET DIAGNOSTICS payload_count = ROW_COUNT;

    UPDATE rearm.package_settings
       SET record_data = (record_data - 'enabled')
           || jsonb_build_object('state', CASE WHEN record_data->>'enabled' = 'true' THEN 'ENABLED' ELSE 'DISABLED' END)
     WHERE record_data->>'mode' IS DISTINCT FROM 'FOLLOW_PERSPECTIVE' AND NOT (record_data ? 'state');
    GET DIAGNOSTICS settings_count = ROW_COUNT;
    UPDATE rearm.package_settings
       SET record_data = record_data - 'enabled'
     WHERE record_data->>'mode' = 'FOLLOW_PERSPECTIVE' AND record_data ? 'enabled';
    GET DIAGNOSTICS follow_count = ROW_COUNT;

    UPDATE rearm.sbom_profiles
       SET record_data = record_data
           || jsonb_build_object('componentScope',
                  CASE record_data->>'optionalDependencies' WHEN 'EXCLUDE' THEN 'RUNTIME_ONLY' ELSE 'ALL' END,
                  'excludedScope', 'EXCLUDE', 'personalData', 'EXCLUDE', 'localPaths', 'EXCLUDE')
     WHERE record_data->>'dependencyDepth' IS NOT NULL AND NOT (record_data ? 'componentScope');
    GET DIAGNOSTICS profile_count = ROW_COUNT;

    RAISE NOTICE 'package data converted: % submissions ACTIVE -> FINAL, % WITHDRAWN -> CANCELLED; % notification payloads; % package settings; % SBOM profiles',
        final_count, cancelled_count, payload_count, settings_count + follow_count, profile_count;

    SELECT count(*), string_agg(uuid::text, ',' ORDER BY uuid) INTO found_count, found_uuids
      FROM rearm.notification_subscriptions
     WHERE record_data->'filter'->>'celExpression' ~ '\msubmission(State|Act)\M';
    IF found_count > 0 THEN
        RAISE WARNING 'notification subscriptions whose filter names submissionState or submissionAct: % (uuids: %)',
            found_count, found_uuids;
    ELSE
        RAISE NOTICE 'notification subscriptions whose filter names submissionState or submissionAct: 0 (uuids: )';
    END IF;
END $$;

-- 11. The name fda belongs to ReARM Pro's built-in SBOM profile from now on. An organisation that stored its own fda keeps it as
-- fda-custom (or fda-custom-2, ...), with every setting that names it. The artifact tag is how the next TEA publish finds the
-- published SBOM, so its serial number stays. Revisions, last_updated_date and rearm.audit are not touched.
DO $$
DECLARE
    fda_org UUID;
    new_name TEXT;
    suffix INTEGER;
    row_count BIGINT;
BEGIN
    FOR fda_org IN SELECT DISTINCT org FROM rearm.sbom_profiles WHERE name = 'fda' ORDER BY org LOOP
        new_name := 'fda-custom';
        suffix := 1;
        WHILE EXISTS (SELECT 1 FROM rearm.sbom_profiles WHERE org = fda_org AND name = new_name)
           OR EXISTS (SELECT 1 FROM rearm.package_settings WHERE org = fda_org AND record_data->>'sbomProfile' = new_name)
           OR EXISTS (SELECT 1 FROM rearm.tea_profiles
                       WHERE org = fda_org AND record_data->'profiles' @> jsonb_build_array(new_name))
           -- count(*) here so the GIN index on record_data is used
           OR 0 < (SELECT count(*) FROM rearm.artifacts WHERE record_data @> jsonb_build_object('org', fda_org,
                       'tags', jsonb_build_array(jsonb_build_object('key', 'teaProfileName', 'value', new_name)))) LOOP
            suffix := suffix + 1;
            new_name := 'fda-custom-' || suffix;
        END LOOP;
        UPDATE rearm.sbom_profiles
           SET name = new_name, record_data = jsonb_set(record_data, '{name}', to_jsonb(new_name), false)
         WHERE org = fda_org AND name = 'fda';
        GET DIAGNOSTICS row_count = ROW_COUNT;
        UPDATE rearm.package_settings SET record_data = jsonb_set(record_data, '{sbomProfile}', to_jsonb(new_name))
         WHERE org = fda_org AND record_data->>'sbomProfile' = 'fda';
        UPDATE rearm.tea_profiles
           SET record_data = jsonb_set(record_data, '{profiles}',
                   (SELECT jsonb_agg(CASE WHEN p = 'fda' THEN new_name ELSE p END ORDER BY i)
                      FROM jsonb_array_elements_text(record_data->'profiles') WITH ORDINALITY AS x(p, i)))
         WHERE org = fda_org AND record_data->'profiles' @> '["fda"]';
        UPDATE rearm.artifacts
           SET record_data = jsonb_set(record_data, '{tags}',
                   (SELECT jsonb_agg(CASE WHEN t @> '{"key": "teaProfileName", "value": "fda", "removable": "NO"}'
                                          THEN jsonb_set(t, '{value}', to_jsonb(new_name)) ELSE t END ORDER BY i)
                      FROM jsonb_array_elements(record_data->'tags') WITH ORDINALITY AS x(t, i)))
         WHERE record_data @> jsonb_build_object('org', fda_org,
                   'tags', '[{"key": "teaProfileName", "value": "fda", "removable": "NO"}]'::jsonb);
        RAISE NOTICE 'SBOM profiles named fda: organisation %, % rows renamed %', fda_org, row_count, new_name;
    END LOOP;
END $$;
