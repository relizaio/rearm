// The three kinds of free text in the bulk dialog (FDAW-171 3.2): exported, kept in ReARM, audit only.
// One pattern in all three halves: a label with a tag naming the kind, a help line saying where the text
// goes, and one legend above the first box. Every sentence is pinned by bulkTextKinds.spec.ts.

export type BulkTextKind = 'EXPORTED' | 'KEPT' | 'AUDIT'

export const BULK_TEXT_TAG: Record<BulkTextKind, string> =
    { EXPORTED: 'Exported', KEPT: 'Kept in ReARM', AUDIT: 'Audit log only' }

/** The tag's colour: exported text is the one that leaves ReARM. */
export function bulkTextTagType (kind: BulkTextKind): 'warning' | 'default' {
    return kind === 'EXPORTED' ? 'warning' : 'default'
}

export const BULK_TEXT_LEGEND = 'Exported text goes out with the SBOM or the FDA package. Text kept in ReARM is'
    + ' shown here only. The audit note is written to the audit log and never leaves ReARM.'

export const SUPPORT_JUSTIFICATION_HELP = 'Written into the SBOM of every selected component, and printed in the FDA'
    + ' package\'s support addendum where no level is stated. It must be true of every one of them.'
export const EOS_UNKNOWN_TEXT_HELP = 'The package prints only the reason you chose, never this text.'
export const SUPPORT_REASON_HELP = 'Why this sweep is made; written to every audit row of it.'
export const HASH_EXPLANATION_HELP = 'Printed in the FDA package\'s missing-information document.'
export const HASH_REASON_HELP = 'Written to the audit log of this change.'
export const SUPPLIER_VALUE_HELP = 'Written into the SBOM of every matching component that has no supplier entered'
    + ' by a person or a rule, in every release and export that holds the component; it replaces the supplier the'
    + ' uploaded SBOM names. A component that already has a supplier in ReARM, entered or given by an overlay rule,'
    + ' is skipped.'
export const SUPPLIER_REASON_HELP = 'Written to the audit log of this sweep.'

/** The party field, here and in the single-component dialog (3.4, D-3): whose component it is. */
export const SUPPORT_PARTY_LABEL = 'Whose component is it?'
export const SUPPORT_PARTY_HELP = 'First party: your organization\'s own component. Third party: someone else\'s'
    + ' project (open source or a supplier\'s) that you do not control. Exported in the SBOM.'

/** The ecosystem and namespace fields (3.3). */
export const ECOSYSTEM_LABEL = 'Ecosystem (purl type)'
export const ECOSYSTEM_PLACEHOLDER = 'Choose an ecosystem'
export const ECOSYSTEM_HELP = 'The package type in each component\'s purl, such as npm, maven or deb. Not the supplier.'
export const NAMESPACE_LABEL = 'Namespace'
export const NAMESPACE_PLACEHOLDER = 'Choose a namespace'
export const NAMESPACE_HELP = 'The purl namespace, such as debian or @angular.'
