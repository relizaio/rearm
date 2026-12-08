const EXTERNAL_PUBLIC_COMPONENTS_ORG = '00000000-0000-0000-0000-000000000000'

// Vulnerability severity colors
const VULNERABILITY_COLORS = {
    CRITICAL: '#f86c6b',
    HIGH: '#fd8c00',
    MEDIUM: '#ffc107',
    LOW: '#4dbd74',
    UNASSIGNED: '#777'
}

// Violation type colors
const VIOLATION_COLORS = {
    LICENSE: 'blue',
    SECURITY: 'red',
    OPERATIONAL: 'grey'
}

// KEV (known-exploited) series color: deliberately outside the severity
// palette -- KEV is an exploitation signal, not a severity level.
const KEV_SERIES_COLOR = '#7c3aed'
// Release header EPSS pill: a probability, not a severity, so none of the severity colours.
const EPSS_PILL_COLOR = '#546e7a'

// Combined findings colors for charts (domain/range arrays for Vega-Lite)
const FINDINGS_CHART_COLORS = {
    domain: ['Critical Vulnerabilities', 'High Vulnerabilities', 'Medium Vulnerabilities', 'Low Vulnerabilities', 'Unassigned Vulnerabilities', 'KEV Vulnerabilities', 'License Violations', 'Security Violations', 'Operational Violations'],
    range: [VULNERABILITY_COLORS.CRITICAL, VULNERABILITY_COLORS.HIGH, VULNERABILITY_COLORS.MEDIUM, VULNERABILITY_COLORS.LOW, VULNERABILITY_COLORS.UNASSIGNED, KEV_SERIES_COLOR, VIOLATION_COLORS.LICENSE, VIOLATION_COLORS.SECURITY, VIOLATION_COLORS.OPERATIONAL]
}

const PACKAGE_TYPES = ['MAVEN', 'NPM', 'NUGET', 'GEM', 'PYPI', 'CONTAINER']
const CDX_TYPES = [ 'APPLICATION', 'FRAMEWORK', 'LIBRARY', 'CONTAINER', 'PLATFORM', 'OPERATING_SYSTEM', 'DEVICE', 'DEVICE_DRIVER', 'FIRMWARE', 
    'FILE', 'MACHINE_LEARNING_MODEL', 'DATA', 'CRYPTOGRAPHIC_ASSET']
const OPERATING_SYSTEMS = ['WINDOWS', 'MACOS', 'LINUX', 'ANDROID', 'CHROMEOS', 'IOS', 'OTHER']
const CPU_ARCHITECTURES = ['AMD64', 'I386', 'PPC', 'ARMV7', 'ARMV8', 'IA32', 'MIPS', 'RISCV64', 'S390', 'S390X', 'OTHER']

const VERSION_TYPES = [
    {
        label: 'SemVer (Major.Minor.Patch-Modifier+Metadata)',
        value: 'semver'
    },
    {
        label: 'Ubuntu CalVer (YY.0M.Micro)',
        value: 'YY.0M.Micro'
    },

    {
        label: 'Four-Part (Major.Minor.Patch.Nano-Modifier)',
        value: 'four_part'
    },
    {
        label: 'Youtube_dl CalVer (YYYY.0M.0D)',
        value: 'YYYY.0M.0D'
    },
    {
        label: 'Pytz CalVer (YYYY.MM)',
        value: 'YYYY.MM'
    },
    {
        label: 'Teradata CalVer (YY.MM.Minor.Micro)',
        value: 'YY.MM.Minor.Micro'
    },
    {
        label: 'Single Component (Major)',
        value: 'Major'
    },
    {
        label: 'Custom',
        value: 'custom_version'
    }
]

const BRANCH_VERSION_TYPES = [
    {
        label: 'Feature Branch Default (Branch.Micro)',
        value: 'Branch.Micro'
    },
    {
        label: 'Feature Branch Calver (YYYY.0M.Branch.Micro)',
        value: 'YYYY.0M.Branch.Micro'
    },
    {
        label: 'SemVer (Major.Minor.Patch-Modifier+Metadata)',
        value: 'semver'
    },
    {
        label: 'Ubuntu CalVer (YY.0M.Micro)',
        value: 'YY.0M.Micro'
    },
    {
        label: 'Four-Part (Major.Minor.Patch.Nano-Modifier)',
        value: 'four_part'
    },
    {
        label: 'Single Component (Major)',
        value: 'Major'
    },    
    {
        label: 'Custom',
        value: 'custom_version'
    }
]

const LIFECYCLE_OPTIONS = [
    {label: 'Cancelled', key: 'CANCELLED'},
    {label: 'Rejected', key: 'REJECTED'},
    {label: 'Pending', key: 'PENDING'},
    {label: 'Draft', key: 'DRAFT'},
    {label: 'Assembled', key: 'ASSEMBLED'},
    {label: 'Ready to Ship', key: 'READY_TO_SHIP'},
    {label: 'Shipped', key: 'GENERAL_AVAILABILITY'},
    {label: 'End of Marketing', key: 'END_OF_MARKETING'},
    {label: 'End of Distribution', key: 'END_OF_DISTRIBUTION'},
    {label: 'End of Support', key: 'END_OF_SUPPORT'},
    {label: 'End of Life', key: 'END_OF_LIFE'}
]

const LIFECYCLE_VALUE_OPTIONS = LIFECYCLE_OPTIONS.map((lo: any) => {return {label: lo.label, value: lo.key}})

enum TeaArtifactChecksumType {
    MD5,
    SHA_1,
    SHA_256,
    SHA_384,
    SHA_512,
    SHA3_256,
    SHA3_384,
    SHA3_512,
    BLAKE2B_256,
    BLAKE2B_384,
    BLAKE2B_512,
    BLAKE3,
}

const TEA_ARTIFACT_CHECKSUM_TYPES = [
    {value: 'MD5', label: 'MD5'},
    {value: 'SHA_1', label: 'SHA1'},
    {value: 'SHA_256', label: 'SHA_256'},
    {value: 'SHA_384', label: 'SHA_384'},
    {value: 'SHA_512', label: 'SHA_512'},
    {value: 'SHA3_256', label: 'SHA3_256'},
    {value: 'SHA3_384', label: 'SHA3_384'},
    {value: 'SHA3_512', label: 'SHA3_512'},
    {value: 'BLAKE2B_256', label: 'BLAKE2B_256'},
    {value: 'BLAKE2B_384', label: 'BLAKE2B_384'},
    {value: 'BLAKE2B_512', label: 'BLAKE2B_512'},
    {value: 'BLAKE3', label: 'BLAKE3'},
]

const CONTENT_TYPES = [
    {value: 'OCI', label: 'OCI'},
    {value: 'PLAIN_JSON', label: 'Plain JSON'},
    {value: 'OCTET_STREAM', label: 'Octet Stream'},
    {value: 'PLAIN_XML', label: 'Plain XML'},
]

const PERMISSION_TYPES: string[] = ['NONE', 'READ_ONLY', 'READ_WRITE']
const PERMISSION_TYPES_WITH_ADMIN: string[] = ['NONE', 'ESSENTIAL_READ', 'READ_ONLY', 'READ_WRITE', 'ADMIN']
// Identifier types offered on a component, and the vocabulary behind SPECIFICATION.
// A SPECIFICATION identifier says the component IS a document of a well-known kind -- the
// design-stage counterpart of TEA's compliance documents -- so the value is picked from a
// list rather than typed, and the backend refuses anything outside it.
const IDENTIFIER_TYPES = [
    { label: 'PURL', value: 'PURL' },
    { label: 'TEI', value: 'TEI' },
    { label: 'CPE', value: 'CPE' },
    { label: 'Compliance document', value: 'COMPLIANCE_DOCUMENT' },
    { label: 'Specification', value: 'SPECIFICATION' }
]

// The closed list of a COMPLIANCE_DOCUMENT identifier's value: the 21 values of the TEA 1.0.0
// compliance-document-type, in the specification's order, and the server refuses any other.
// Values are TEA's wire form (FEDRAMP, upper case); labels are for people. The picker offers no
// typed value. complianceDocumentTypes.spec.ts compares this list with the TEA 1.0.0 specification
// file under backend/src/test/resources/schema, so a specification update that is not followed
// here fails that spec.
const COMPLIANCE_DOCUMENT_TYPES = [
    { label: 'SOC 2 Type I', value: 'SOC_2_TYPE_I' },
    { label: 'SOC 2 Type II', value: 'SOC_2_TYPE_II' },
    { label: 'SOC 3', value: 'SOC_3' },
    { label: 'ISO 27001', value: 'ISO_27001' },
    { label: 'ISO 27017', value: 'ISO_27017' },
    { label: 'ISO 27018', value: 'ISO_27018' },
    { label: 'ISO 27701', value: 'ISO_27701' },
    { label: 'ISO 42001', value: 'ISO_42001' },
    { label: 'PCI DSS', value: 'PCI_DSS' },
    { label: 'HIPAA', value: 'HIPAA' },
    { label: 'FedRAMP', value: 'FEDRAMP' },
    { label: 'GDPR', value: 'GDPR' },
    { label: 'CSA STAR', value: 'CSA_STAR' },
    { label: 'NIST 800-53', value: 'NIST_800_53' },
    { label: 'NIST 800-171', value: 'NIST_800_171' },
    { label: 'CMMC', value: 'CMMC' },
    { label: 'HITRUST', value: 'HITRUST' },
    { label: 'TISAX', value: 'TISAX' },
    { label: 'Cyber Essentials', value: 'CYBER_ESSENTIALS' },
    { label: 'Cyber Essentials Plus', value: 'CYBER_ESSENTIALS_PLUS' },
    { label: 'EU Declaration of Conformity', value: 'EU_DECLARATION_OF_CONFORMITY' }
]

const SPECIFICATION_TYPES = [
    { label: 'Concept of operations', value: 'CONOPS' },
    { label: 'Use cases', value: 'USE_CASES' },
    { label: 'Requirements', value: 'REQUIREMENTS' },
    { label: 'Functions', value: 'FUNCTIONS' },
    { label: 'Product breakdown', value: 'PRODUCT_BREAKDOWN' },
    { label: 'Interfaces', value: 'INTERFACES' },
    { label: 'Data model', value: 'DATA_MODEL' },
    { label: 'Architecture', value: 'ARCHITECTURE' },
    { label: 'Detailed design', value: 'DETAILED_DESIGN' },
    { label: 'UX concept', value: 'UX_CONCEPT' },
    { label: 'Test plan', value: 'TEST_PLAN' },
    { label: 'Glossary', value: 'GLOSSARY' },
    { label: 'Decision record (ADR)', value: 'DECISION_RECORD' },
    { label: 'Threat model', value: 'THREAT_MODEL' },
    { label: 'System model', value: 'SYSTEM_MODEL' }
]

const PERMISSION_FUNCTIONS: string[] = [
    'FINDING_ANALYSIS_READ',
    'FINDING_ANALYSIS_WRITE',
    'ARTIFACT_DOWNLOAD',
    'LIFECYCLE_UPDATE',
    'SBOM_PROBING',
    // DEVOPS_READ / DEVOPS_WRITE gate every instance and cluster
    // surface (mirrors the backend PermissionFunction enum). Required
    // for both manual auth and FREEFORM keys; INSTANCE / CLUSTER api
    // keys keep their object-bound semantics and don't need
    // function-level grants.
    'DEVOPS_READ',
    'DEVOPS_WRITE',
    // Authorises a FREEFORM key (or user) to spin up a new feature
    // set on a PRODUCT with selected dependency-branch overrides
    // applied on top of the BASE feature set's dep config. Granted
    // at PermissionScope.COMPONENT on the product.
    'VERSION_FEATURESET',
    // Publish, re-publish and hide releases on the Transparency Exchange
    // API (TEA). For users and RBAC keys at the organization, a perspective,
    // a product or a component. TEA_READ, the function an EXTERNAL key
    // carries, is deliberately absent: no editor offers it.
    'PUBLISH_EXTERNALLY',
    // Gates every AI-Agent surface — agents, sessions, model
    // ontologies, the programmatic session lifecycle, and the
    // policy CRUD (saas). Org-wide and unique among functions in
    // that it is visible / grantable at ESSENTIAL_READ — agents
    // shouldn't need READ_WRITE just to initialize a session.
    'AGENT',
    // Gates the Distribution module surface (clients, sites, shipments,
    // devices, device events) for non-admin users and FREEFORM keys.
    'DISTRIBUTION',
    // Gate the declarative configuration surface (export / apply of spec
    // files through the programmatic API). WRITE implies READ.
    'CONFIGURATION_READ',
    'CONFIGURATION_WRITE',
    // Gate a task board (board-permissions.md §2.2): BOARD_READ reads it,
    // BOARD_AGENT works it (task next, assign, sign off, publish),
    // BOARD_WRITE runs it (register, authorize, holds, the coordinator
    // seat). BOARD_AGENT and BOARD_WRITE imply BOARD_READ. Offered on the
    // organization, a perspective (it covers the boards hanging off it)
    // and a board; never on a product or component, where they mean
    // nothing. Floor READ_ONLY, so not offered at ESSENTIAL_READ.
    'BOARD_READ',
    'BOARD_AGENT',
    'BOARD_WRITE'
]
// The board functions, and what a grant on one board (scope BOARD) offers:
// the board functions and the configuration pair a board file needs.
const BOARD_FUNCTIONS: string[] = ['BOARD_READ', 'BOARD_AGENT', 'BOARD_WRITE']
const BOARD_SCOPE_FUNCTIONS: string[] = [...BOARD_FUNCTIONS, 'CONFIGURATION_READ', 'CONFIGURATION_WRITE']
// Functions that are grantable at the ESSENTIAL_READ permission type.
// Most org-wide functions only make sense alongside READ_ONLY/READ_WRITE
// (you can't usefully grant DEVOPS_WRITE to a user without write
// access), but AGENT explicitly works at ESSENTIAL_READ — the function
// is the gate, the type only sets the floor.
const ESSENTIAL_READ_PERMISSION_FUNCTIONS: string[] = ['AGENT']
// The organization-wide levels the grants editor offers on an EXTERNAL key
// (task TEA-3): it reads what the organization published on TEA, or nothing.
const EXTERNAL_KEY_ORG_PERMISSION_TYPES: string[] = ['NONE', 'READ_ONLY']
const ARTIFACT_COVERAGE_TYPES = [
    {label: 'Dev', value: 'DEV'},
    {label: 'Test', value: 'TEST'},
    {label: 'Build Time', value: 'BUILD_TIME'}
]

const ARTIFACT_COVERAGE_TYPE_COLORS: Record<string, string> = {
    DEV: '#2080f0',
    TEST: '#18a058',
    BUILD_TIME: '#f0a020'
}

const ARTIFACT_LIFECYCLE_TYPES = [
    {label: 'Design', value: 'DESIGN'},
    {label: 'Source', value: 'SOURCE'},
    {label: 'Build', value: 'BUILD'},
    {label: 'Analyzed', value: 'ANALYZED'},
    {label: 'Deployed', value: 'DEPLOYED'},
    {label: 'Runtime', value: 'RUNTIME'},
    {label: 'Test', value: 'TEST'}
]

const ARTIFACT_LIFECYCLE_TYPE_COLORS: Record<string, string> = {
    DESIGN: '#8b5cf6',
    SOURCE: '#6366f1',
    BUILD: '#3b82f6',
    ANALYZED: '#06b6d4',
    DEPLOYED: '#10b981',
    RUNTIME: '#f59e0b',
    TEST: '#ef4444'
}

const BATCH_MODE_HELP = {
    description: 'Batch mode allows you to search for multiple components at once.',
    formatInfo: 'Accepts plain text (one package per line, optionally with version separated by tab) or JSON array format.',
    examplePlain: '@posthog/clickhouse\\n@fishingbooker/react-loader\\t1.0.7',
    exampleJson: '[{"name": "lodash", "version": "4.17.21"}, {"name": "express"}]'
}

export default {
    VersionTypes: VERSION_TYPES,
    BranchVersionTypes: BRANCH_VERSION_TYPES,
    ExternalPublicComponentsOrg: EXTERNAL_PUBLIC_COMPONENTS_ORG,
    SpawnInstancePermissionId: '00000000-0000-0000-0000-000000000002',
    RelizaRedirectLocalStorage: 'relizaRedirect',
    InstanceType: { 
        STANDALONE_INSTANCE: 'STANDALONE_INSTANCE',
        CLUSTER_INSTANCE: 'CLUSTER_INSTANCE',
        CLUSTER: 'CLUSTER'
    },
    ArtifactStoredIn: {
        REARM: 'REARM',
        EXTERNALLY: 'EXTERNALLY'
    },
    CdxTypes: CDX_TYPES.map((pt: string) => {return {label: pt, value: pt}}),
    PackageTypes: PACKAGE_TYPES.map((pt: string) => {return {label: pt, value: pt}}),
    OperatingSystems: OPERATING_SYSTEMS.map((pt: string) => {return {label: pt, value: pt}}),
    CpuArchitectures: CPU_ARCHITECTURES.map((pt: string) => {return {label: pt, value: pt}}),
    LifecycleOptions: LIFECYCLE_OPTIONS,
    LifecycleValueOptions: LIFECYCLE_VALUE_OPTIONS,
    TeaArtifactChecksumType,
    TeaArtifactChecksumTypes: TEA_ARTIFACT_CHECKSUM_TYPES,
    ContentTypes: CONTENT_TYPES,
    ArtifactCoverageTypes: ARTIFACT_COVERAGE_TYPES,
    ArtifactCoverageTypeColors: ARTIFACT_COVERAGE_TYPE_COLORS,
    ArtifactLifecycleTypes: ARTIFACT_LIFECYCLE_TYPES,
    ArtifactLifecycleTypeColors: ARTIFACT_LIFECYCLE_TYPE_COLORS,
    BatchModeHelp: BATCH_MODE_HELP,
    VulnerabilityColors: VULNERABILITY_COLORS,
    KevSeriesColor: KEV_SERIES_COLOR,
    EpssPillColor: EPSS_PILL_COLOR,
    ViolationColors: VIOLATION_COLORS,
    FindingsChartColors: FINDINGS_CHART_COLORS,
    PermissionTypes: PERMISSION_TYPES,
    PermissionTypesWithAdmin: PERMISSION_TYPES_WITH_ADMIN,
    PermissionFunctions: PERMISSION_FUNCTIONS,
    EssentialReadPermissionFunctions: ESSENTIAL_READ_PERMISSION_FUNCTIONS,
    ExternalKeyOrgPermissionTypes: EXTERNAL_KEY_ORG_PERMISSION_TYPES,
    BoardFunctions: BOARD_FUNCTIONS,
    BoardScopeFunctions: BOARD_SCOPE_FUNCTIONS,
    IdentifierTypes: IDENTIFIER_TYPES,
    SpecificationTypes: SPECIFICATION_TYPES,
    ComplianceDocumentTypes: COMPLIANCE_DOCUMENT_TYPES
}
