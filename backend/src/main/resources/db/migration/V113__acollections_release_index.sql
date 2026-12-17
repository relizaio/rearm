-- The artifact collections of a release are read by release alone (VariableQueries.FIND_ACOLLECTIONS_BY_RELEASE,
-- behind Release.releaseCollection, the TEA collection endpoints and every collection resolve). The unique
-- index acollection_release_version leads with the version, so that read scanned the whole table: about
-- 650 ms per release on a table of 145k rows, paid once per release a GraphQL document reaches.
-- Plain build (SHARE lock: reads continue, writes wait), see V73 and V80 for why not CONCURRENTLY inside Flyway.
CREATE INDEX IF NOT EXISTS acollections_release_idx
    ON rearm.acollections ((record_data->>'release'));
ANALYZE rearm.acollections;
