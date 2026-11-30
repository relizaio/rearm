-- FDAW-58 (FDAW-20 C2a, ARCHITECTURE r5 3.2): overlay rules. An organization states a supplier once, by purl
-- type, namespace or name; the rule pass writes it as one RULE row per matching component key beside the
-- MANUAL row of V116. The audit learns which row a write was of. Rerunnable; no foreign keys, as the V83,
-- V97, V108, V109 and V116 tables. Forward-only: a Pro build from before this release cannot load a
-- RULE overlay row.

-- Every existing audit row is of a MANUAL row (V116 wrote no other); the V116 immutability trigger covers
-- the new column as it covers every other.
ALTER TABLE rearm.sbom_component_overlay_audit ADD COLUMN IF NOT EXISTS provenance TEXT NOT NULL DEFAULT 'MANUAL';
CREATE INDEX IF NOT EXISTS sbom_component_overlays_org_provenance ON rearm.sbom_component_overlays (org, provenance);

-- One row per rule; never deleted, so a rule's uuid and version stay resolvable for every row naming them.
-- version moves on every save, status changes included; applied_version is the version the last finished
-- pass applied, so applied_version < version is a pending rule.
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
