-- Upstream ingestion (TPF-181..TPF-184): the configured upstream sources, the followed items and their runs, the
-- ingested releases and snapshots, the schedule, drift, one-offs and the supplier VEX import work list. ReARM Pro
-- behaviour; the tables are created in both editions because the migrations are one set (as rearm.webhooks is).
--
-- One migration for the whole feature: the integration branch grew it as V106..V115, one file per board task, and
-- they are squashed here before the merge to main. The result is the schema those ten files produce, column for column
-- and in the same column order (a column a later file added with ALTER TABLE is the last of its table here, in the
-- order it was added); the UPDATE that filled upstream_follows.backfilled for follows that existed before it is gone,
-- because no row exists when the tables are created.
--
-- Every instant is timestamptz and is written from the feature's Clock. No FOREIGN KEY (coding principles):
-- references are uuids and readers tolerate a dangling one.

-- ===== Sources (TPF-181) =====

-- One configured, trusted upstream server of an organization (kind TEA today), with its stored credential and the
-- bookkeeping of its last probe and of its schedule.
--
-- record_data is the house envelope, written through UpstreamSourceData by the audited save funnel.
-- These columns are deliberately outside it:
--   credential     the ciphertext of the stored credential (EncryptionService). Outside record_data because audit
--                  copies record_data whole: inside, every replaced or removed credential would stay in rearm.audit
--                  for ever. Not mapped by the JPA entity; read and written only by the native statements of
--                  UpstreamCredentialVault.
--   probe_*        the last probe: bookkeeping, no revision and no audit row. Mapped read-only by the entity and
--                  written only by native statements, so a whole-record save cannot overwrite a stamp. Typed columns,
--                  because the claim and the stale check compare them in SQL.
--   next_sync      when the schedule starts the source's next sync; null until the first tick that finds the source
--                  (it is due then).
--   sync_failures  the source's failed syncs in a row, 0 after a sync that completed.
-- org is a uuid inside record_data, as in every table.
CREATE TABLE rearm.upstream_sources (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    revision integer NOT NULL default 0,
    schema_version integer NOT NULL default 0,
    created_date timestamptz NOT NULL default now(),
    last_updated_date timestamptz NOT NULL default now(),
    record_data jsonb NOT NULL,
    credential text NULL,
    probe_request uuid NULL,
    probe_requested timestamptz NULL,
    probe_state text NULL,
    probe_result text NULL,
    probe_finished timestamptz NULL,
    next_sync timestamptz NULL,
    sync_failures integer NOT NULL default 0
);

-- One source per (organization, kind, normalised root) among the sources that are not archived: an archived source
-- reserves neither its root nor its name. The service checks before it writes; this index is what holds under
-- concurrent creates, and its violation is answered as the typed refusal DUPLICATE_ROOT.
CREATE UNIQUE INDEX upstream_sources_org_kind_locator
    ON rearm.upstream_sources ((record_data->>'org'), (record_data->>'kind'), (record_data->>'locator'))
    WHERE record_data->>'status' <> 'ARCHIVED';

-- One name per organization, compared without case, among the sources that are not archived.
CREATE UNIQUE INDEX upstream_sources_org_name
    ON rearm.upstream_sources ((record_data->>'org'), lower(record_data->>'name'))
    WHERE record_data->>'status' <> 'ARCHIVED';

CREATE INDEX upstream_sources_org ON rearm.upstream_sources ((record_data->>'org'));

-- The hourly probe budget of an organization: one row per organization, charged by one
-- INSERT ... ON CONFLICT DO UPDATE statement, so the limit holds across backend pods.
CREATE TABLE rearm.upstream_probe_budgets (
    org uuid NOT NULL PRIMARY KEY,
    window_start timestamptz NOT NULL,
    probes integer NOT NULL
);

-- ===== Following items (TPF-182) =====

-- Typed columns for what SQL compares or keys on, record_data for the rest.

-- One ReARM product or component per (organization, source, upstream kind, upstream uuid), and one item per ReARM
-- component: the item-level "ingested from" link. The house envelope, audited. changed_by_run: the SYNC run that
-- created the item (a new component) or changed its depth (ADAPT); the end of that run reads the items it names for
-- its alerts (bookkeeping, written in place: no revision, no audit row).
CREATE TABLE rearm.upstream_items (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    revision integer NOT NULL default 0,
    schema_version integer NOT NULL default 0,
    created_date timestamptz NOT NULL default now(),
    last_updated_date timestamptz NOT NULL default now(),
    org uuid NOT NULL,
    source uuid NOT NULL,
    upstream_kind text NOT NULL,
    upstream_uuid uuid NOT NULL,
    component uuid NOT NULL,
    depth integer NOT NULL,
    record_data jsonb NOT NULL,
    changed_by_run uuid NULL,
    CONSTRAINT upstream_items_key UNIQUE (org, source, upstream_kind, upstream_uuid),
    CONSTRAINT upstream_items_component UNIQUE (component)
);
CREATE INDEX upstream_items_changed_by_run ON rearm.upstream_items (changed_by_run) WHERE changed_by_run IS NOT NULL;

-- An administrator's decision to follow one item of one source; one ACTIVE follow per item. backfilled: when a
-- BACKFILL run of the follow first ended COMPLETED or COMPLETED_WITH_FAILURES; null until then. A run requested while
-- it is null is a BACKFILL, after it a SYNC (bookkeeping, written in place: no revision, no audit row).
CREATE TABLE rearm.upstream_follows (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    revision integer NOT NULL default 0,
    schema_version integer NOT NULL default 0,
    created_date timestamptz NOT NULL default now(),
    last_updated_date timestamptz NOT NULL default now(),
    org uuid NOT NULL,
    source uuid NOT NULL,
    item uuid NOT NULL,
    status text NOT NULL,
    record_data jsonb NOT NULL,
    backfilled timestamptz NULL
);
CREATE UNIQUE INDEX upstream_follows_item_active ON rearm.upstream_follows (item) WHERE status = 'ACTIVE';
CREATE INDEX upstream_follows_org ON rearm.upstream_follows (org);
CREATE INDEX upstream_follows_source ON rearm.upstream_follows (source);

-- One line key of an item mapped to a branch. latest_release and latest_order are written together, in place, by one
-- conditional statement of the engine.
CREATE TABLE rearm.upstream_lines (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    created_date timestamptz NOT NULL default now(),
    org uuid NOT NULL,
    item uuid NOT NULL,
    line_key text NOT NULL,
    branch uuid NOT NULL,
    latest_release uuid NULL,
    latest_order text NULL,
    CONSTRAINT upstream_lines_key UNIQUE (item, line_key),
    CONSTRAINT upstream_lines_branch UNIQUE (branch)
);

-- PREPARE's stored answer. request is the claim of the one task that may fill the row; releases is the root item's
-- compact release list (at most 10000 entries of at most 256 characters of version), read only in pages and for the
-- scope preview, never served whole.
CREATE TABLE rearm.upstream_preparations (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    created_date timestamptz NOT NULL default now(),
    org uuid NOT NULL,
    source uuid NOT NULL,
    upstream_kind text NOT NULL,
    upstream_uuid uuid NOT NULL,
    request uuid NOT NULL,
    state text NOT NULL,
    failure text NULL,
    source_failure text NULL,
    finished timestamptz NULL,
    expires timestamptz NOT NULL,
    root text NOT NULL,
    record_data jsonb NOT NULL,
    releases jsonb NULL
);
CREATE INDEX upstream_preparations_org ON rearm.upstream_preparations (org);

-- ===== Runs (TPF-182, TPF-183) =====

-- One row per run of one follow or of one one-off. Bookkeeping: no envelope, no revision, no audit row. A run is
-- inserted QUEUED in the transaction of its request, with who asked for it (origin); the engine claims, runs and ends
-- it. sync: the sync that queued the run; null for a run a person or a confirmation asked for. one_off: the one-off the
-- run is of. A run is of a follow or of a one-off, never both and never neither.
CREATE TABLE rearm.upstream_ingest_runs (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    created_date timestamptz NOT NULL default now(),
    org uuid NOT NULL,
    source uuid NOT NULL,
    follow uuid NULL,
    kind text NOT NULL,
    origin text NOT NULL,
    state text NOT NULL,
    stop_reason text NULL,
    source_failure text NULL,
    claim uuid NULL,
    heartbeat timestamptz NULL,
    not_before timestamptz NULL,
    attempts integer NOT NULL default 0,
    started timestamptz NULL,
    finished timestamptz NULL,
    record_data jsonb NOT NULL,
    sync uuid NULL,
    one_off uuid NULL,
    CONSTRAINT upstream_ingest_runs_follow_or_one_off CHECK ((follow IS NULL) <> (one_off IS NULL))
);
-- One QUEUED or RUNNING run per follow.
CREATE UNIQUE INDEX upstream_ingest_runs_follow_live ON rearm.upstream_ingest_runs (follow) WHERE state IN ('QUEUED', 'RUNNING');
-- One QUEUED or RUNNING run per one-off: the twin of upstream_ingest_runs_follow_live.
CREATE UNIQUE INDEX upstream_ingest_runs_one_off_live ON rearm.upstream_ingest_runs (one_off)
    WHERE state IN ('QUEUED', 'RUNNING');
-- The running runs of an organization (the engine's cap).
CREATE INDEX upstream_ingest_runs_org_state ON rearm.upstream_ingest_runs (org, state);
-- The runs an organization created in a window (the hourly limit of runs started by hand).
CREATE INDEX upstream_ingest_runs_org_created ON rearm.upstream_ingest_runs (org, created_date);
CREATE INDEX upstream_ingest_runs_sync ON rearm.upstream_ingest_runs (sync) WHERE sync IS NOT NULL;
-- Retention of runs (ended runs created more than 90 days ago, the newest of every follow kept): the age, and the
-- runs of a follow by age (which also serves the run lists of a follow, newest first).
CREATE INDEX upstream_ingest_runs_created ON rearm.upstream_ingest_runs (created_date);
CREATE INDEX upstream_ingest_runs_follow_created ON rearm.upstream_ingest_runs (follow, created_date);
-- The runs of a one-off, newest first (UpstreamOneOff.lastRun).
CREATE INDEX upstream_ingest_runs_one_off_created ON rearm.upstream_ingest_runs (one_off, created_date)
    WHERE one_off IS NOT NULL;

-- ===== Releases (TPF-182, TPF-183) =====

-- One row per (item, upstream release): the "ingested from" link at release level and the engine's result for that
-- upstream release. Bookkeeping: no envelope, no revision, no audit row. The states are text (HELD needs no type).
--   gone_since      the release left the upstream list (a root item's row, marked from a list read completely) or its
--                   re-read answered not found (a component item's row); null while it is present.
--   checked         the last time a SYNC run re-read the release; the re-read takes the least recently checked rows
--                   first.
--   drift           why a release did not fit its item's lines (UpstreamDriftKind) when a SYNC run met it; set on a
--                   HELD row, and on a row ADAPT ingested although it drifted.
--   drift_accepted  when an administrator accepted a HELD row by a reconfiguration; the next run places it without
--                   judgement.
--   one_off         the one-off whose run created the row; such a row is frozen: no run of a follow marks, re-reads or
--                   judges it, until a run of a follow resolves that release and clears the column (adoption).
CREATE TABLE rearm.upstream_releases (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    created_date timestamptz NOT NULL default now(),
    last_updated_date timestamptz NOT NULL default now(),
    org uuid NOT NULL,
    source uuid NOT NULL,
    item uuid NOT NULL,
    upstream_uuid uuid NOT NULL,
    release uuid NULL,
    state text NOT NULL,
    failure text NULL,
    line uuid NULL,
    last_run uuid NULL,
    record_data jsonb NOT NULL,
    gone_since timestamptz NULL,
    checked timestamptz NULL,
    drift text NULL,
    drift_accepted timestamptz NULL,
    one_off uuid NULL,
    CONSTRAINT upstream_releases_key UNIQUE (item, upstream_uuid)
);
-- One upstream release row per ReARM release.
CREATE UNIQUE INDEX upstream_releases_release ON rearm.upstream_releases (release) WHERE release IS NOT NULL;
CREATE INDEX upstream_releases_item_state ON rearm.upstream_releases (item, state);
-- The release rows of one run: its end state and counters, also after a resume.
CREATE INDEX upstream_releases_last_run ON rearm.upstream_releases (last_run);
CREATE INDEX upstream_releases_item_checked ON rearm.upstream_releases (item, checked);
-- The held releases of a run, read at its end for the DRIFT_HELD alert, and the pending list of a follow.
CREATE INDEX upstream_releases_item_held ON rearm.upstream_releases (item, created_date) WHERE state = 'HELD';
CREATE INDEX upstream_releases_one_off ON rearm.upstream_releases (one_off) WHERE one_off IS NOT NULL;

-- One reference of a product release to a component, as the supplier listed it, and what the engine made of it. A
-- reference listed twice is one row; a re-run upserts and leaves a LINKED row alone.
CREATE TABLE rearm.upstream_release_refs (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    upstream_release uuid NOT NULL,
    component_upstream_uuid uuid NOT NULL,
    pinned_upstream_release uuid NULL,
    org uuid NOT NULL,
    product_item uuid NOT NULL,
    component_item uuid NULL,
    component_release uuid NULL,
    state text NOT NULL,
    failure text NULL,
    attempts integer NOT NULL default 0,
    created_date timestamptz NOT NULL default now(),
    last_run uuid NULL
);
CREATE UNIQUE INDEX upstream_release_refs_pinned ON rearm.upstream_release_refs (upstream_release, component_upstream_uuid, pinned_upstream_release) WHERE pinned_upstream_release IS NOT NULL;
CREATE UNIQUE INDEX upstream_release_refs_unpinned ON rearm.upstream_release_refs (upstream_release, component_upstream_uuid) WHERE pinned_upstream_release IS NULL;
-- From the product: UpstreamFollow.components.
CREATE INDEX upstream_release_refs_product ON rearm.upstream_release_refs (product_item, component_item);
-- From the component: the second arm of "still updated".
CREATE INDEX upstream_release_refs_component ON rearm.upstream_release_refs (component_item, product_item) WHERE component_item IS NOT NULL;
-- The product releases with a reference that is not settled: the failed, unpinned and held ones are read again by the
-- next run (design 3.5, F-5).
CREATE INDEX upstream_release_refs_open ON rearm.upstream_release_refs (product_item, state)
    WHERE state IN ('FAILED', 'UNPINNED', 'HELD');

-- The line order of an ingested branch (design 3.5.1): the releases of a branch that carry a line order, highest
-- first, for ReleaseRepository.findLineOrderedReleasesOfBranch, its UpToDate twin and
-- ReleaseLiteRepository.findLineOrderedReleasesOfBranchLite. Partial: it holds ingested releases only, so it is empty
-- in CE and for every branch the engine did not make, and the probe every branch window now makes first costs one
-- lookup in it. The predicate and the expressions are spelled as the statements spell them.
--
-- A PLAIN (blocking) build, not CONCURRENTLY, for the reason V105 records (CONCURRENTLY self-deadlocks under
-- community Flyway): one heap scan of rearm.releases that evaluates the predicate per row and holds SHARE on the table
-- for its duration (reads continue, release writes wait); no row matches at the upgrade.
-- IF NOT EXISTS: an operator may hand-apply this index before upgrading.
CREATE INDEX IF NOT EXISTS releases_branch_line_order ON rearm.releases
    ((record_data->>'branch'), ((record_data->>'lineOrder') COLLATE "C") DESC)
    WHERE record_data->>'lineOrder' IS NOT NULL;

-- ===== Snapshot (TPF-182) =====

-- Insert-only tables: a collection version and its file rows are written once, in the transaction that commits them,
-- and never updated or deleted.

-- One ingested collection version per (upstream release row, upstream collection version).
CREATE TABLE rearm.upstream_collections (
    upstream_release uuid NOT NULL,
    version integer NOT NULL,
    org uuid NOT NULL,
    release uuid NOT NULL,
    run uuid NOT NULL,
    created_date timestamptz NOT NULL default now(),
    schema_version integer NOT NULL default 0,
    fingerprint text NOT NULL,
    record_data jsonb NOT NULL,
    CONSTRAINT upstream_collections_pk PRIMARY KEY (upstream_release, version)
);
CREATE INDEX upstream_collections_release ON rearm.upstream_collections (release);
-- The collection versions a run committed, read at the end of the run (a SYNC run commits later versions of releases
-- whose rows it does not write, so the run is not reachable through the release rows' last_run).
CREATE INDEX upstream_collections_run ON rearm.upstream_collections (run);

-- One file row per manifest row of a collection version, kept or not.
CREATE TABLE rearm.upstream_collection_files (
    upstream_release uuid NOT NULL,
    version integer NOT NULL,
    number integer NOT NULL,
    org uuid NOT NULL,
    release uuid NOT NULL,
    artifact uuid NULL,
    outcome text NOT NULL,
    reason text NULL,
    upstream_artifact uuid NOT NULL,
    upstream_artifact_version integer NOT NULL,
    media_type text NOT NULL,
    sha256 text NULL,
    record_data jsonb NOT NULL,
    CONSTRAINT upstream_collection_files_pk PRIMARY KEY (upstream_release, version, number)
);
CREATE INDEX upstream_collection_files_artifact ON rearm.upstream_collection_files (artifact) WHERE artifact IS NOT NULL;
CREATE INDEX upstream_collection_files_release ON rearm.upstream_collection_files (release);

-- ===== Syncs (TPF-183) =====

-- One row per sync of a source: the set of runs the schedule (origin SCHEDULED) or a person (MANUAL) queued for the
-- follows of one source in one pass. state is RUNNING until the scheduler closes it COMPLETED,
-- COMPLETED_WITH_FAILURES or FAILED; stop_reason and source_failure are those of the run that ended a FAILED sync.
-- record_data holds who asked (MANUAL) and the counters written at the close. Bookkeeping: no envelope, no revision,
-- no audit row; every write is a native statement.
CREATE TABLE rearm.upstream_syncs (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    created_date timestamptz NOT NULL default now(),
    org uuid NOT NULL,
    source uuid NOT NULL,
    origin text NOT NULL,
    state text NOT NULL,
    stop_reason text NULL,
    source_failure text NULL,
    finished timestamptz NULL,
    record_data jsonb NOT NULL
);
-- At most one sync of a source at a time: two triggers that overlap insert one RUNNING row; the loser's insert
-- conflicts here and is answered as already running.
CREATE UNIQUE INDEX upstream_syncs_source_running ON rearm.upstream_syncs (source) WHERE state = 'RUNNING';
-- The syncs of a source, newest first (lastSync, upstreamSyncs).
CREATE INDEX upstream_syncs_source_created ON rearm.upstream_syncs (source, created_date);
-- The manual syncs of an organization in the last hour (the limit of "sync now").
CREATE INDEX upstream_syncs_org_created ON rearm.upstream_syncs (org, created_date);
-- Retention: ended syncs older than 90 days.
CREATE INDEX upstream_syncs_created ON rearm.upstream_syncs (created_date);

-- ===== One-offs (TPF-183) =====

-- One row per TEI a member asked for. state: RESOLVING, AMBIGUOUS, REFUSED or QUEUED (the run of the matched release
-- was queued; INGESTED, FAILED and ADOPTED are read from that run and the release rows). source: the matched source,
-- null until matched. claim: the resolve task's, which the task's writes and the vault's open carry.
-- upstream_release: the chosen product release. item: the product's item, once the run found or created it.
-- record_data: the TEI as given, who asked, the candidates, the unmatched roots, the expiry and the fine failure.
-- Bookkeeping: no envelope, no revision, no audit row; every write is a native statement.
CREATE TABLE rearm.upstream_one_offs (
    uuid uuid NOT NULL UNIQUE PRIMARY KEY default gen_random_uuid(),
    created_date timestamptz NOT NULL default now(),
    org uuid NOT NULL,
    source uuid NULL,
    state text NOT NULL,
    failure text NULL,
    claim uuid NULL,
    upstream_release uuid NULL,
    item uuid NULL,
    record_data jsonb NOT NULL
);
-- The one-offs of an organization, newest first, and those it created in a window (the hourly limit of resolves).
CREATE INDEX upstream_one_offs_org_created ON rearm.upstream_one_offs (org, created_date);
-- The one-offs that wait: the limit of one RESOLVING one-off per organization and the expiry by the tick.
CREATE INDEX upstream_one_offs_waiting ON rearm.upstream_one_offs (org, state) WHERE state IN ('RESOLVING', 'AMBIGUOUS');
-- Retention: REFUSED one-offs older than 90 days.
CREATE INDEX upstream_one_offs_refused ON rearm.upstream_one_offs (created_date) WHERE state = 'REFUSED';

-- ===== Supplier VEX import (TPF-184) =====

-- One row per stored supplier VEX document (a newly stored artifact row of document class VEX), written in the
-- transaction that commits the document's collection version, whatever the source's mode is.
-- artifact: the ReARM artifact row of the document. release: the ingested ReARM release; upstream_release: the
-- upstream release row. collection_version and number: the file row that first stored it; upstream_artifact and
-- upstream_artifact_version: the supplier's identity of the document.
-- state: PENDING, IMPORTED, NOT_IMPORTED or FAILED. reason: a stored reason of UpstreamVexImportReason, an enum name
-- only (never the parser's text). mode_used: the mode handed to the VEX import (the source's mode, or STAGE for a
-- document the lowering rule held). attempts, not_before, finished_date: retry bookkeeping. wait_since: from when the
-- wait for an inventory is counted. withdraw_requested: set when the source is switched to REJECT.
-- The five counts are the import's, set on IMPORTED only. Bookkeeping: no envelope, no revision, no audit row; every
-- write is a native statement.
CREATE TABLE rearm.upstream_vex_imports (
    artifact uuid NOT NULL PRIMARY KEY,
    org uuid NOT NULL,
    source uuid NOT NULL,
    release uuid NOT NULL,
    upstream_release uuid NOT NULL,
    collection_version integer NOT NULL,
    number integer NOT NULL,
    upstream_artifact_version integer NOT NULL,
    upstream_artifact uuid NOT NULL,
    state text NOT NULL,
    reason text NULL,
    mode_used text NULL,
    attempts integer NOT NULL default 0,
    not_before timestamptz NOT NULL,
    finished_date timestamptz NULL,
    wait_since timestamptz NOT NULL,
    withdraw_requested timestamptz NULL,
    statements_total integer NULL,
    proposals_staged integer NULL,
    proposals_accepted integer NULL,
    statements_unmatched integer NULL,
    statements_errored integer NULL,
    created_date timestamptz NOT NULL default now(),
    last_updated_date timestamptz NOT NULL default now()
);
-- The importer's pick: the rows that wait, by when they are due.
CREATE INDEX upstream_vex_imports_due ON rearm.upstream_vex_imports (not_before) WHERE state = 'PENDING';
-- The withdrawal after a switch to REJECT: the marked rows, oldest first.
CREATE INDEX upstream_vex_imports_withdraw ON rearm.upstream_vex_imports (withdraw_requested)
    WHERE withdraw_requested IS NOT NULL;
-- The versions of one document: the pair (upstream release row, upstream artifact).
CREATE INDEX upstream_vex_imports_document ON rearm.upstream_vex_imports (upstream_release, upstream_artifact);
-- The rows of a source (a change of its mode).
CREATE INDEX upstream_vex_imports_source ON rearm.upstream_vex_imports (source);
-- The rows of a release (a later SBOM brings back the rows that found no inventory).
CREATE INDEX upstream_vex_imports_org_release ON rearm.upstream_vex_imports (org, release);
