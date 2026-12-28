import { defineConfig  } from 'vitepress'

function navbar() {
    return [
        { text: 'Home', link: '/' },
        { text: 'Concepts', link: '/concepts/' },
        { text: 'Getting Started', link: '/get-started/' },
        { text: 'Workflows', link: '/workflows/' },
        { text: 'Integrations', link: '/integrations/' },
        { text: 'Tutorials', link: '/tutorials/' },
    ]
}

function sidebar() {
    return [
        {text: 'Getting Started', link: '/get-started/', items: [
          {text: 'Add a User to Managed ReARM Pro', link: '/get-started/create-pro-user'}
        ]},
        {text: 'Installation', link: '/installation/', items: [
          {text: 'Egress Policy of the rebom Pod', link: '/installation/rebom-egress'}
        ]},
        {text: 'Concepts', link: '/concepts/'},        
        {text: 'Workflows', link: '/workflows/', items: [
          {text: 'Bootstrap an AI Agent', link: '/workflows/agentic'},
          {text: 'Task Boards as Files', link: '/workflows/agent-boards-as-files'},
          {text: 'Bundling & Auto-Integrate', link: '/workflows/bundling'},
          {text: 'Monorepos', link: '/workflows/monorepos'},
          {text: 'Self-Registering Components', link: '/workflows/self-registration'},
          {text: 'License Compliance', link: '/workflows/license-compliance'},
          {text: 'Auditing Findings', link: '/workflows/auditing-findings'},
          {text: 'Importing VEX', link: '/workflows/importing-vex'},
          {text: 'Safety Context', link: '/workflows/safety-context'},
          {text: 'Supplier Safety Levels vs Your Safety Class', link: '/workflows/supplier-safety-levels'},
          {text: 'Supply Chain Forensics', link: '/workflows/supply-chain-forensics'},
          {text: 'Exporting Compliance Artifacts', link: '/workflows/exporting-compliance-artifacts'},
          {text: 'SBOM Support Attestation', link: '/workflows/sbom-support-attestation'},
          {text: 'FDA checker rules', link: '/workflows/fda-checker-rules'},
          {text: 'Scoring an SBOM', link: '/workflows/sbom-scoring'},
          {text: 'Signing exported SBOMs', link: '/workflows/signing-exported-sboms'},
          {text: 'Pull Requests', link: '/workflows/pull-requests'},
          {text: 'Committers & Commit Signing', link: '/workflows/committers'},
          {text: 'ReARM Pro Only', collapsed: false, items: [
            {text: 'DevOps: Instances & Delivery', link: '/workflows/devops'},
            {text: 'Supplier Intake over TEA', link: '/workflows/supplier-intake'},
            {text: 'Threat Models and System Models', link: '/workflows/threat-models'},
            {text: 'Regulatory Packages and Submissions', link: '/workflows/regulatory-packages'},
            {text: 'FDA premarket, start to finish', link: '/workflows/fda-premarket-walkthrough'},
            {text: 'Awareness date and the 30/60-day flag', link: '/workflows/fda-awareness-date'},
            {text: 'Residual risk conclusion and update plan', link: '/workflows/fda-residual-risk-and-update-plan'},
            {text: 'Record of review, not a signature', link: '/workflows/fda-record-of-review'},
            {text: 'Validating ReARM for FDA', link: '/workflows/fda-validation-support'},
            {text: 'Readiness rules', link: '/workflows/readiness-rules'},
            {text: 'Regulated output changes', link: '/workflows/regulated-output-changes'}
          ]}
        ]},
        {text: 'Configure', link: '/configure/', items: [
          {text: 'Users and User Groups Permissions', link: '/configure/user-and-user-group-permissions'},
          {text: 'Teams', link: '/configure/teams'},
          {text: 'Programmatic Access', link: '/configure/programmatic-access'},
          {text: 'Component Ownership', link: '/configure/component-ownership'},
          {text: 'Notifications', link: '/configure/notifications'},
          {text: 'Approval Queues', link: '/configure/approval-queues'}
        ]},
        {text: 'Transparency Exchange API', link: '/tea/' },
        {text: 'Cyber Resilience Act', items: [
          {text: 'EU CRA Compliance', link: '/cra/eu-cra-compliance'}
        ]},
        {text: 'Integrations', link: '/integrations/',
          items: [
            {text: 'ReARM CLI', link: '/integrations/rearmcli'},
            {text: 'BEAR', link: '/integrations/bear'},
            {text: 'GitHub Actions', link: '/integrations/githubActions',
              items: [
                {text: 'Build Pipelines', link: '/integrations/githubActionsBuild'},
                {text: 'Cosign and Sigstore', link: '/integrations/githubActionsCosign'},
                {text: 'Workflow Triggers', link: '/integrations/githubActionsTriggers'},
                {text: 'Pull Request Validation', link: '/integrations/githubValidate'},
                {text: 'Federated (Keyless) Login', link: '/integrations/githubActionsFederated'}
              ]
            },
            {text: 'GitLab', link: '/integrations/gitlab',
              items: [
                {text: 'Trigger GitLab CI/CD', link: '/integrations/gitlabTrigger'}
              ]
            },
            {text: 'Azure DevOps', link: '/integrations/ado',
              items: [
                {text: 'Build Container Pipeline', link: '/integrations/adoPipeline'},
                {text: 'Trigger Pipeline', link: '/integrations/adoTrigger'}
              ]
            },
            {text: 'Jenkins', link: '/integrations/jenkins',
              items: [
                {text: 'Trigger Jenkins Pipeline', link: '/integrations/jenkinsTrigger'}
              ]
            },
            {text: 'Slack', link: '/integrations/slack'},
            {text: 'Microsoft Teams', link: '/integrations/msteams'},
            {text: 'Microsoft Sentinel', link: '/integrations/sentinel'},
            {text: 'Email', link: '/integrations/email'},
            {text: 'Dependency-Track', link: '/integrations/dtrack',
              items: [
                {text: 'Dependency-Track 5 Helm Chart', link: '/integrations/dtrackChart'}
              ]
            },
            {text: 'CISA KEV', link: '/integrations/cisaKev'},
            {text: 'VulnCheck KEV', link: '/integrations/vulncheckKev'},
            {text: 'Supplier TEA Servers', link: '/integrations/supplierTea'},
            {text: 'Identity Providers', link: '/integrations/identityProviders',
              items: [
                {text: 'Microsoft', link: '/integrations/identityProviders/microsoft'}
              ]
            },
          ]
        },
        {text: 'Video Learning Series', link: '/learning-series/' },
        {text: 'Tutorials', link: '/tutorials/', items: [
          {text: 'Upload First BOM', link: '/tutorials/first-bom'},
          {text: 'Publish First SBOM over TEA', link: '/tutorials/publish-over-tea'},
          {text: 'Docker on GitHub Actions', link: '/tutorials/github-actions-docker'},
          {text: 'ReARM as Version Manager', link: '/tutorials/using-rearm-as-version-manager'},
          {text: 'Search by SBOM Components', link: '/tutorials/search-releases-by-sbom-components'}
        ]}
    ]
}

// Generated pages the image build holds to their exact bytes (see the Dockerfile), so the ReARM Pro
// banner of the other pages cannot be written into them. It is added here when they are rendered:
// "(ReARM Pro)" leaves the title and the banner follows it. The files do not change.
const PINNED_PRO_PAGES = ['workflows/readiness-rules.md', 'workflows/regulated-output-changes.md']

function proBannerOnPinnedPages(md) {
    md.core.ruler.after('normalize', 'pinned-pro-banner', (state) => {
        const page = state.env?.relativePath
        if (state.inlineMode || !PINNED_PRO_PAGES.includes(page)) return
        const src = state.src.replace(/^(# .*?) \(ReARM Pro\)(.*)\n/m, '$1$2\n\n::: warning ReARM Pro only\n:::\n')
        if (src === state.src) throw new Error(page + ': no title with "(ReARM Pro)" to replace with the banner')
        state.src = src
    })
}

export default defineConfig ({
  lang: 'en-CA',
  title: 'ReARM',
  titleTemplate: ':title | ReARM Documentation',
  description: 'ReARM - System to Manage Releases, SBOMs, xBOMs',
  head: [
    ['meta', { name: 'robots', content: 'index, follow' }],
    ['meta', { property: 'og:type', content: 'website' }],
    ['meta', { property: 'og:site_name', content: 'ReARM Documentation' }],
    ['meta', { property: 'og:title', content: 'ReARM Documentation - Release and SBOM Governance Platform for the Agentic Era' }],
    ['meta', { property: 'og:description', content: 'SBOMs, xBOMs and every other artifact - stored for 10+ years, versioned and audit-ready' }],
    ['meta', { property: 'og:url', content: 'https://docs.rearmhq.com' }],
    ['meta', { property: 'og:image', content: 'https://docs.rearmhq.com/logo.png' }],
    ['link', { rel: 'canonical', href: 'https://docs.rearmhq.com' }],
  ],
  markdown: {
    config: proBannerOnPinnedPages
  },
  themeConfig: {
    nav: navbar(),
    sidebar: sidebar(),
    contributors: false,
    footer: {
      copyright: 'Copyright © 2019-2026. Reliza Incorporated.'
    },
    search: {
      provider: 'local'
    },
    socialLinks: [
      {icon: 'github', link: 'https://github.com/relizaio/rearm'}
    ],
    logo: { src: '/logo.png' }
  },
  sitemap: {
    hostname: 'https://docs.rearmhq.com'
  }
})