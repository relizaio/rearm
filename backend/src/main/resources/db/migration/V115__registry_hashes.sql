-- FDAW-168 (2026-11-FDA-WORKFLOW board, architecture round 4 section 3.3; built as FDAW-207): the instance-wide
-- cache of package registry hash lookups. One row per lookup key (npm, pypi or maven name, version and selector, as
-- RegistryHashKey.lookupKey() builds it). No org column and nothing that names who asked: a registry's published
-- file and digest are public and the same for every organization. record_data holds the checked hashes, the
-- registry, the mirror flag, the file name, fetchedAt and, for AMBIGUOUS, fileCount.

CREATE TABLE rearm.registry_hashes (
  uuid uuid PRIMARY KEY,
  lookup_key text NOT NULL UNIQUE,
  ecosystem text NOT NULL,
  state text NOT NULL,
  attempts int NOT NULL DEFAULT 0,
  next_attempt_at timestamptz NOT NULL,
  record_data jsonb NOT NULL DEFAULT '{}'::jsonb,
  created_date timestamptz NOT NULL,
  last_updated_date timestamptz NOT NULL
);
CREATE INDEX registry_hashes_due ON rearm.registry_hashes (next_attempt_at) WHERE state IN ('PENDING','NOT_FOUND','FAILED');

-- FDAW-266 (2026-11-FDA-WORKFLOW board, architecture round 6 section 3.1 items 3 to 6; built as FDAW-275): one
-- row per (old component row, new component row) pair a canonical repoint met, in one organisation, written by
-- the first repoint that meets the pair (INSERT ... ON CONFLICT DO NOTHING, in the repoint's transaction). It
-- records what the re-link carried: the support and MANUAL overlay outcomes (fixed values the server writes)
-- and, per fact, the old row's revision as last carried (or as seen at the first meeting) and the new row's
-- revision right after the copy wrote it. No foreign keys to sbom_components: the old row may be collected
-- later, so both canonical texts are stored.
CREATE TABLE rearm.sbom_component_relinks (
  uuid uuid PRIMARY KEY,
  org uuid NOT NULL,
  old_component_uuid uuid NOT NULL,
  old_canonical_purl text NOT NULL,
  new_component_uuid uuid NOT NULL,
  new_canonical_purl text NOT NULL,
  canonical_form_version int NOT NULL,
  support_outcome text NOT NULL,
  overlay_outcome text NOT NULL,
  support_source_revision int,
  support_target_revision int,
  overlay_source_revision int,
  overlay_target_revision int,
  created_date timestamptz NOT NULL,
  last_updated_date timestamptz NOT NULL,
  CONSTRAINT sbom_component_relinks_pair_unique UNIQUE (org, old_component_uuid, new_component_uuid)
);
CREATE INDEX sbom_component_relinks_old_canonical ON rearm.sbom_component_relinks (org, old_canonical_purl);

-- FDAW-276 (2026-11-FDA-WORKFLOW board, FDAW-266 architecture round 6 section 3.3, D-3): the stable identity of the
-- package VEX part. One head per (release, SBOM recipe name, VEX variant) whose uuid is the document serial, and one
-- immutable row per version: the normalised content digest, the described release SBOM pin (both columns null for
-- none) and the artifact, artifact version and sha256 of the first package part that carried the version, whose bytes
-- every later part of that version repeats. A pair of its own, so the TEA VEX (release_vexes) keeps its single writer.

CREATE TABLE rearm.package_vexes (
  uuid uuid PRIMARY KEY,
  org uuid NOT NULL,
  release uuid NOT NULL,
  recipe text NOT NULL,
  variant text NOT NULL,
  latest_version int NOT NULL,
  created_date timestamptz NOT NULL DEFAULT now(),
  last_updated_date timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT package_vexes_identity UNIQUE (release, recipe, variant)
);

CREATE TABLE rearm.package_vex_versions (
  uuid uuid NOT NULL,
  version int NOT NULL,
  org uuid NOT NULL,
  release uuid NOT NULL,
  content_digest text NOT NULL,
  sbom_serial uuid,
  sbom_version int,
  artifact uuid NOT NULL,
  artifact_version text,
  sha256 text NOT NULL,
  created_date timestamptz NOT NULL DEFAULT now(),
  created_by uuid,
  CONSTRAINT package_vex_versions_pk PRIMARY KEY (uuid, version),
  CONSTRAINT package_vex_versions_pin CHECK ((sbom_serial IS NULL) = (sbom_version IS NULL))
);

-- FDAW-199 (2026-11-FDA-WORKFLOW board, architecture round 4 section 3.2): the README of each package version,
-- stored once (at Finalize, or for a version finalized earlier at its first Final-zip download) and served verbatim
-- by every download. Insert-only in the backend (SubmissionVersionReadmeRepository has no update and no delete; the
-- entity is @Immutable); like every record table, no trigger and no foreign key: the database does not enforce it.
-- stored_by is the uuid of the user whose act stored the row (no IP: the row is never erased).

CREATE TABLE IF NOT EXISTS rearm.submission_version_readmes (
  submission uuid NOT NULL,
  version int NOT NULL,
  org uuid NOT NULL,
  readme bytea NOT NULL,
  readme_sha256 text NOT NULL CHECK (readme_sha256 ~ '^[0-9a-f]{64}$'),
  rendered_names jsonb NOT NULL,
  origin text NOT NULL CHECK (origin IN ('FINALIZE', 'FIRST_DOWNLOAD')),
  stored_at timestamptz NOT NULL,
  stored_by uuid,
  product_version text,
  backend_version text,
  CONSTRAINT submission_version_readmes_stored_by CHECK (origin = 'FINALIZE' OR stored_by IS NOT NULL),
  CONSTRAINT submission_version_readmes_pk PRIMARY KEY (submission, version)
);
