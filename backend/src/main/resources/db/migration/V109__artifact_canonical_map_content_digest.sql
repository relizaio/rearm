-- SAFE-12: an SBOM re-uploaded in place is parsed again when its content changed.
--
-- Each artifact_canonical_map row records the REARM digest (rebom's normalized bomDigest) of the
-- content whose parse its canonical holds. Null means the row was written before this change and
-- has not been resolved yet (the repair job SbomComponentService.sweepLegacyCanonicalDigests stamps
-- or moves it), or the artifact had no REARM digest when it was mapped.
--
-- artifact_canonical_map_content_digest_idx serves the org-bound digest lookups of the resolution
-- (ArtifactCanonicalMapRepository.findCanonicalByContentDigest). The pending index serves the repair
-- job's keyset scan over the null rows (findLegacyRowsAfter), ordered by (canonical, artifact); it
-- empties as rows are stamped, so its steady state holds only the rows of digest-less artifacts.
--
-- Plain (blocking) builds, for V102's reason (CONCURRENTLY self-deadlocks under community Flyway):
-- the table holds one row per mapped BOM artifact (57k on the largest known instance). No data
-- change here: the repair of rows stale today is the scheduler job, bounded per tick (V72 header:
-- V66's one-shot repair timed out on large instances).
ALTER TABLE rearm.artifact_canonical_map ADD COLUMN IF NOT EXISTS content_digest text;

CREATE INDEX IF NOT EXISTS artifact_canonical_map_content_digest_idx
    ON rearm.artifact_canonical_map (org, content_digest)
    WHERE content_digest IS NOT NULL;

CREATE INDEX IF NOT EXISTS artifact_canonical_map_content_digest_pending_idx
    ON rearm.artifact_canonical_map (canonical_artifact_uuid, artifact_uuid)
    WHERE content_digest IS NULL;

ANALYZE rearm.artifact_canonical_map;
