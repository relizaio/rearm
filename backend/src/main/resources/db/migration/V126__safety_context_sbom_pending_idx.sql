-- SPDX-License-Identifier: AGPL-3.0-only
-- SAFE-3: the sweep of safety levels still waiting for their release's SBOM reconcile (REQ-312,
-- REQ-315) reads PENDING SBOM_PENDING proposals across orgs by release uuid. Nothing else; no
-- foreign keys (repo convention).
CREATE INDEX safety_context_proposals_sbom_pending_idx ON rearm.safety_context_proposals ((record_data->>'releaseUuid'))
WHERE record_data->>'status' = 'PENDING' AND record_data->>'matchStatus' = 'SBOM_PENDING';
