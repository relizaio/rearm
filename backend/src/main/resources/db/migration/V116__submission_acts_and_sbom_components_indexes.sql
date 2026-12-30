-- Two indexes for two reads that no index served (FDAW-348 and FDAW-350, one file by the human's decision of
-- 2026-12-21). No data change.
--
-- 1. sbom_components (org, lower(record_data->>'name')), FDAW-350 (FDAW-325 Finding 9): the canonical re-link
--    detector and its one-off run (CanonicalRelinkService.mappedSiblings) read sbom_components with
--    SbomComponentRepository.findMappedCandidatesByOrgFoldedNameVersion: org = :org AND
--    lower(record_data->>'name') = lower(:name). No earlier index had that expression, so each probe had to read
--    every (mapped) component of the org and filter by name. This index lets the planner read only the rows of
--    one (org, folded name). The query must keep lower(<alias>.record_data->>'name') as an expression the planner
--    can match to this index, and the condition octet_length(<alias>.record_data->>'name') <= 512, or the planner
--    cannot use a partial index.
--    NAME LENGTH BOUND: a btree entry cannot exceed 2704 bytes (V90), and the name is uploaded text with no length
--    check. The WHERE leaves a name over 512 bytes out of the index, so that neither this build nor a later insert
--    can fail on it (V103's bound, for the same reason). The query does not offer such a component; no real
--    package name comes near 512 bytes.
-- 2. submission_acts (org, kind), FDAW-348 (FDAW-325 Finding 7): the organization Submissions list
--    (submissionsOfOrg -> SubmissionService.listOfOrg -> discarded) reads the acts of the organization's discarded
--    drafts with SubmissionActRepository.listActsOfDiscardedDrafts, whose subquery filters submission_acts on org
--    and kind = 'DISCARD_DRAFT'. V107 indexed this table by uuid, submission, draft and release only, so no index
--    served that subquery. This index serves it as one (org, kind) range, and its leading column is usable by the
--    query's outer org filter.
--
-- Plain (blocking) builds, not CONCURRENTLY, for the reason V73 documents: community Flyway holds its history
-- lock connection idle-in-transaction while a non-transactional script runs on a second one, and CONCURRENTLY
-- waits on it forever. Flyway runs this file as one transaction, so each table's SHARE lock is held to the end of
-- the file: reads continue, writes wait. The large table comes first, so that writes of submission_acts wait only
-- for their own short build. An installation that cannot afford the pause can build the same indexes by hand with
-- CONCURRENTLY before upgrading (the same statement, its WHERE included). A cancelled or failed CONCURRENTLY
-- build leaves an invalid index behind, which IF NOT EXISTS would adopt silently, so an invalid one is dropped and
-- rebuilt (V80's guard; a valid index of the name is trusted, for V80's reasons). That DROP INDEX takes an ACCESS EXCLUSIVE lock, so in that one case reads of
-- the table wait too: drop an invalid leftover by hand before upgrading.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_class c
               JOIN pg_namespace n ON n.oid = c.relnamespace
               JOIN pg_index i ON i.indexrelid = c.oid
               WHERE n.nspname = 'rearm'
                 AND c.relname = 'sbom_components_org_lower_name_idx'
                 AND NOT i.indisvalid) THEN
        DROP INDEX rearm.sbom_components_org_lower_name_idx;
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS sbom_components_org_lower_name_idx
    ON rearm.sbom_components (org, (lower(record_data->>'name')))
    WHERE octet_length(record_data->>'name') <= 512;

-- An expression index has no statistics until the table is analysed (V80).
ANALYZE rearm.sbom_components;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_class c
               JOIN pg_namespace n ON n.oid = c.relnamespace
               JOIN pg_index i ON i.indexrelid = c.oid
               WHERE n.nspname = 'rearm'
                 AND c.relname = 'submission_acts_org_kind'
                 AND NOT i.indisvalid) THEN
        DROP INDEX rearm.submission_acts_org_kind;
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS submission_acts_org_kind
    ON rearm.submission_acts (org, kind);

ANALYZE rearm.submission_acts;
