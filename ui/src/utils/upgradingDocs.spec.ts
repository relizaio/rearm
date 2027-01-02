// FDAW-335 (architecture-4 section 4): the installation page's Upgrading subsection for the FDA premarket workflow
// release says what the design lists, links resolve, and nothing internal or closed-claim leaks into public text.
import { describe, expect, it } from 'vitest'
import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const DOCS = resolve(__dirname, '../../../documentation_site/docs')
const page = readFileSync(resolve(DOCS, 'installation/index.md'), 'utf8')
const HEADING = '### Upgrading to the release with the FDA premarket workflow changes {#fda-premarket-workflow-2026-12}'

const start = page.indexOf(HEADING)
const rest = page.slice(start + HEADING.length)
const nextH3 = rest.search(/^### /m)
const section = start < 0 ? '' : HEADING + (nextH3 < 0 ? rest : rest.slice(0, nextH3))

// A numbered item of the section: from its bold lead to the next top-level numbered item.
const item = (lead: string): string => {
    const from = section.indexOf(lead)
    expect(from, lead).toBeGreaterThan(-1)
    const after = section.slice(from + lead.length)
    const next = after.search(/^\d+\. \*\*/m)
    return section.slice(from, next < 0 ? section.length : from + lead.length + next)
}
const bullet = (lead: string): string => {
    const from = section.indexOf('- ' + lead)
    expect(from, lead).toBeGreaterThan(-1)
    const after = section.slice(from + 2)
    const next = after.search(/^ {3}- /m)
    return section.slice(from, next < 0 ? section.length : from + 2 + next)
}
const slug = (h: string): string => h.toLowerCase().replace(/\{#[^}]*\}/g, '').trim().replace(/[^\w\s-]/g, '').replace(/\s+/g, '-')

describe('Upgrading to the FDA premarket workflow release (FDAW-335)', () => {
    it('1. sits once inside Upgrading, before the rearm-postgres subsection', () => {
        expect(page.split(HEADING).length - 1).toBe(1)
        const upgrading = page.indexOf('\n## Upgrading\n')
        expect(upgrading).toBeGreaterThan(-1)
        expect(start).toBeGreaterThan(upgrading)
        expect(start).toBeLessThan(page.indexOf('### Moving to rearm-postgres 0.1.7'))
        expect(page.slice(upgrading + '\n## Upgrading\n'.length, start)).not.toMatch(/^## /m)
    })

    it('2. states the deploy order', () => {
        expect(section).toContain('Deploy rebom first and let it start, then the backend, then the UI')
        expect(section).toContain('do not deploy them all at once')
        expect(section).not.toContain('or all three at once')
        expect(section).toContain("Do not run this release's UI against an older backend")
    })

    it('3. carries the wire names, refusal texts and enum constants', () => {
        for (const w of ['fdaSbomProfile', 'sbomRecipe', 'fdaProfile', 'recipeStatus', 'MedicalDeviceProfileStatus',
            'MedicalDeviceRecipeStatus', 'ORG_FDA_PROFILE', 'includeDevClassifiedComponents', 'permissions: required',
            'External (TEA) keys are unchanged: a left-out list still removes their grants.',
            'must be the organization', '.scope: required', 'permissionType', 'UNCONTROLLED_RISK_CONFLICT', 'PERSON_DECISION_REQUIRED',
            'JUSTIFICATION_REQUIRED', 'CHANGE_DRAFT_REASON', 'CHANGE_DRAFT_DOCUMENTATION_LEVEL', 'CLASSIFICATION',
            'METHODS_STATEMENT', 'OVERLAY_SNAPSHOT', 'SAFETY_VIEW', 'SAFETY_IMPACT_REPORT', 'MANUFACTURER_SAFETY_CLASS',
            'The invitation was saved, but the email to the invitee could not be confirmed as sent.',
            'A residual risk conclusion or update plan cannot be recorded on an organization-wide or resource group assessment',
            'An uncontrolled residual risk needs an out-of-cycle update.',
            'Valid email address required, such as name@example.com',
            'User group not found', 'addArtifactProgrammatic', '--allow-import-failure', 'storedIn',
            "out of the SBOM of TEA publications and FDA packages whatever the request asks; the VDR (also a package's VDR part) and the single-artifact download list them",
            'If ReARM cannot read or apply the classifications, nothing is left out and the server logs an error: a JSON export that was not asked to include these components then carries the property reliza:export:devClassificationUnavailable']) {
            expect(section, w).toContain(w)
        }
        expect(section).not.toContain('always out of the SBOM')
        expect(section).not.toContain('the server logs an error.')
    })

    it('4. words the supplier sweep as the human ruled', () => {
        const sweep = bullet('Supplier sweep')
        expect(sweep).toContain('a supplier sweep needs releaseUuid: an organization-wide supplier is set by a SUPPLIER overlay rule (createSbomOverlayRule, or Organization Settings > SBOM Rules)')
        expect(sweep).toContain('release')
        expect(sweep).toContain('unchanged')
        expect(section).not.toMatch(/override/i)
    })

    it('5. says rule sets 8 to 10 refuse Confirm and Finalize', () => {
        expect(item('**Open package drafts.**')).toContain('refuse Confirm and Finalize')
        expect(section).not.toMatch(/advisory/i)
    })

    it('6. links resolve to a page and a heading', () => {
        const links = [...section.matchAll(/\]\(\.\.\/workflows\/([\w-]+)#([\w-]+)\)/g)]
        expect(links.length).toBeGreaterThanOrEqual(2)
        for (const [, file, anchor] of links) {
            const path = resolve(DOCS, 'workflows', file + '.md')
            expect(existsSync(path), file).toBe(true)
            const heads = readFileSync(path, 'utf8').split('\n').filter(l => /^#{1,6} /.test(l))
            const ok = heads.some(h => slug(h.replace(/^#+ /, '')) === anchor || h.includes('{#' + anchor + '}'))
            expect(ok, file + '#' + anchor).toBe(true)
        }
    })

    it('7. holds nothing internal and no false closed claim, and is ASCII', () => {
        for (const re of [/sb1/i, /FDAW-/, /fill at release/i, /V1[01][0-9]/, /OUTOFORDER/i, /flyway_schema_history/,
            /\btask \d+/i, /\bCE\b/, /converts no data/i, /meet only/i, /INVITE_MAIL_NOT_SENT|CONCLUSION_SCOPE_REFUSAL/,
            /unchanged except as listed here/i, /existing calls that do not use them are unchanged/i,
            /always leave them out/i, /user schema[^.]*\bonly\b/i, /every SBOM export, VDR and VEX/i, /logs nothing/i,
            /nothing to do by hand/i, /after December 2026/i, /drop (the )?(five )?(new )?tables?/i,
            /licen[cs]e view/i, /\bseats?\b/i, /seat list/i, /managed service/i]) {
            expect(section, String(re)).not.toMatch(re)
        }
        expect(section).toMatch(/^[\x00-\x7F]*$/)
    })

    it('8. describes the startup re-link', () => {
        const it3 = item('**Database and first start.**')
        for (const w of ['Each time a backend process starts', 'can change existing data', 'cannot be switched off',
            'safe to restart', 'It writes no log line when it starts or ends', 'canonical re-link one-off run failed',
            'canonical re-link detector:']) expect(it3, w).toContain(w)
    })

    it('9. gives the rearm-cli exit codes', () => {
        const vex = bullet('VEX uploads')
        for (const w of ['exits 0', '3 when one of them imported nothing', '1 when the upload itself failed',
            'The exit codes are not new']) expect(vex, w).toContain(w)
    })

    it('10. puts the backup first and states the rollback', () => {
        const backup = section.indexOf('Before upgrading, take a backup of the ReARM database')
        expect(backup).toBeGreaterThan(-1)
        expect(backup).toBeLessThan(section.indexOf('Deploy rebom'))
        const rb = item('**Rollback.**')
        for (const w of ['not a supported rollback', 'restore the database backup taken before the upgrade',
            'loses everything written since the upgrade', 'who concluded and when',
            'conclusion withdrawals with their reasons', 'edit history', 'never delete them',
            'lose a Dev or Runtime classification', 'it leaves no component out as Dev', 'until it is classified again',
            'must be rebuilt again after upgrading again']) expect(rb, w).toContain(w)
    })

    it('11. states the authorization facts and the edge cases', () => {
        for (const w of ['This release adds no permission function, permission scope, permission type or API key type.',
            'an API key cannot call them', 'Finding Analysis Write', 'organization administrator', 'One fallback changed',
            'admit a global administrator and refuse everyone else', 'New queries, mutations and fields are additive.',
            'Some edge cases are also answered differently, among them',
            'One fallback changed: when the stored default organization no longer exists, some installation-wide administration calls that check for an administrator of that organization now admit a global administrator and refuse everyone else; before, they failed with an error for every caller.',
        ]) expect(section, w).toContain(w)
        expect(section).not.toContain('the installation-wide administration calls that check')
    })

    it('12. states which export carries which person-set value (FDAW-379)', () => {
        const b = bullet('Export contents')
        expect(b).toContain('merged release SBOM exports in CycloneDX JSON')
        expect(b).toContain('CSV and Excel exports have no supplier or description column, so of these three only a licence a person set replaces the uploaded one there.')
        expect(b).not.toContain('JSON, CSV and Excel')
    })

    it('13. names the CSV formula prefix under Export contents, in the words of the export page (FDAW-390)', () => {
        const rule = "In a CSV export, a cell that starts with `=`, `+`, `-`, `@`, a tab or a carriage return is written with a leading `'`, so a spreadsheet does not read it as a formula (a scoped group such as `@angular` is written `'@angular`, a version such as `-1` is written `'-1`), and a cell that holds a carriage return is quoted; the header row and Excel exports are unchanged."
        expect(bullet('Export contents')).toContain(rule)
        expect(readFileSync(resolve(DOCS, 'workflows/exporting-compliance-artifacts.md'), 'utf8')).toContain(rule)
    })

    it('14. step 3 names the five migrations and the two indexes with their statements (FDAW-469, design case 13; FDAW-544)', () => {
        const it3 = item('**Database and first start.**')
        for (const w of ['Five database migrations run on their own at start. Two of them come with these changes and change no data.',
            'The fifth comes with [Property Patterns](#property-patterns-2026-12)',
            'builds two indexes on existing tables', '](#url-credentials-own-roots-2026-12)',
            'CREATE INDEX CONCURRENTLY IF NOT EXISTS sbom_components_org_lower_name_idx',
            "WHERE octet_length(record_data->>'name') <= 512;",
            'CREATE INDEX CONCURRENTLY IF NOT EXISTS submission_acts_org_kind']) expect(it3, w).toContain(w)
        expect(section).not.toContain('changes no existing table')
        expect(section).not.toContain('One database migration')
        expect(section).not.toContain('neither changes data')
        expect(section).not.toMatch(/four database migrations|the other two migrations/i)
        const rb = item('**Rollback.**')
        expect(rb).toContain('the column that step 3 of [the URL credential and own-root changes](#url-credentials-own-roots-2026-12) adds')
        expect(rb).not.toContain('the column of step 3')
        expect(rb).toContain('see the Rollback paragraph of [Property Patterns](#property-patterns-2026-12)')
    })

    it('15. step 5 names the draft change and still refuses Confirm and Finalize (FDAW-469, design case 14)', () => {
        const it5 = item('**Open package drafts.**')
        expect(it5).toContain('ReARM changed the documents of this package kind')
        expect(it5).toContain('refuse Confirm and Finalize')
    })

    it('16. the new step lists the other changes, between drafts and API changes, without a closed credential claim (FDAW-469, design case 15)', () => {
        const other = item('**Other changes you may notice.**')
        expect(section.indexOf('**Other changes you may notice.**')).toBeGreaterThan(section.indexOf('**Open package drafts.**'))
        expect(section.indexOf('**Other changes you may notice.**')).toBeLessThan(section.indexOf('**API changes.**'))
        for (const w of ['a new seventh and last column, contained in', 'at the top level of components',
            'reliza:export:containmentDependsOn', 'internal/manifest.json',
            "the release's own package URL at the root of a merged release SBOM", '(token@)', 'without a scheme is removed too',
            'git@ in a git+ssh URL']) expect(other, w).toContain(w)
        expect(section).not.toContain('are written as stored')
        expect(section).not.toContain('git+http or git+https URL so is a user name or token alone')
        expect(section).not.toMatch(/no credentials|carries no credential|all credentials/i)
    })

    it('17. package file names; no -2 known-issue line (FDAW-486, FDAW-544)', () => {
        expect(section).not.toMatch(/internal\/(safety-view|safety-impact-report)\.json/)
        const files = bullet('Safety view and Safety impact report in packages')
        expect(files).toContain('a file under internal/ whose name ends in safety-view.json')
        expect(files).toContain('a file under internal/ whose name ends in safety-impact-report.json')
        expect(section).not.toContain('Known issue, logins in package URLs')
        expect(section).not.toContain('until a later release')
        expect(bullet('User names and passwords in package URLs')).toContain('](#url-credentials-own-roots-2026-12)')
    })
})

describe('Upgrading to the release with the Safety impact report (FDAW-493)', () => {
    const SIR = '### Upgrading to the release with the Safety impact report {#safety-impact-report-2026-12}'
    const at = page.indexOf(SIR)
    const after = page.slice(at + SIR.length)
    const end = after.search(/^### /m)
    const sir = at < 0 ? '' : SIR + (end < 0 ? after : after.slice(0, end))

    it('FDAW-493: the Safety impact report subsection names no migration claim for its release', () => {
        expect(at).toBeGreaterThan(-1)
        expect(sir).not.toContain('There are no steps to take by hand and no database migration')
        expect(sir).toContain('of its own')
        expect(sir).toContain('](#fda-premarket-workflow-2026-12)')
        expect(sir).toContain('](#url-credentials-own-roots-2026-12)')
        expect(sir).toContain('](#property-patterns-2026-12)')
        expect(sir).toContain('five database migrations in all')
        expect(sir).not.toMatch(/four database migrations/i)
        expect(sir).not.toContain('two database migrations')
    })
})

describe('Upgrading to the release with URL credentials removed (FDAW-544)', () => {
    const URL_H = '### Upgrading to the release with wider URL credential removal and own SBOM roots {#url-credentials-own-roots-2026-12}'
    const at = page.indexOf(URL_H)
    const after = page.slice(at + URL_H.length)
    const end = after.search(/^### /m)
    const sub = at < 0 ? '' : URL_H + (end < 0 ? after : after.slice(0, end))
    const step = (lead: string): string => {
        const from = sub.indexOf(lead)
        expect(from, lead).toBeGreaterThan(-1)
        const rest = sub.slice(from + lead.length)
        const next = rest.search(/^\d+\. \*\*/m)
        return sub.slice(from, next < 0 ? sub.length : from + lead.length + next)
    }

    it('N1. sits once inside Upgrading, before the Safety impact report and FDA subsections', () => {
        expect(page.split(URL_H).length - 1).toBe(1)
        const upgrading = page.indexOf('\n## Upgrading\n')
        expect(upgrading).toBeGreaterThan(-1)
        expect(at).toBeGreaterThan(upgrading)
        expect(at).toBeLessThan(page.indexOf('### Upgrading to the release with the Safety impact report'))
        expect(at).toBeLessThan(page.indexOf(HEADING))
        expect(page.slice(upgrading + '\n## Upgrading\n'.length, at)).not.toMatch(/^## /m)
    })

    it('N2. has the ten bold leads in order', () => {
        const leads = ['Back up first.', 'Deploy order.', 'Database and first start.', 'Logs.', 'Data stored before.',
            'Open package drafts.', 'TEA.', 'Other changes you may notice.', 'API and CLI changes.', 'Rollback.']
        const found = [...sub.matchAll(/^\d+\. \*\*([^*]+)\*\*/gm)].map(m => m[1])
        expect(found).toEqual(leads)
    })

    it('N3. deploys rebom first, never all at once', () => {
        const d = step('**Deploy order.**')
        expect(d).toContain('Deploy rebom first')
        expect(d).toContain('Do not deploy them all at once')
    })

    it('N4. data stored before is left as is, with what a reader may notice', () => {
        const s = step('**Data stored before.**')
        for (const w of ['This release does not change data stored before it', 'can block Finalize at the support check',
            'Dependency-Track receives such a stored package URL as stored',
            'change or revoke it where it was issued']) {
            expect(s, w).toContain(w)
        }
        expect(s).not.toContain('reconcile-pending')
        expect(page).not.toMatch(/repairStoredUrlCredentials|stripStoredCredentials|RELIZAPROPS_STRIPSTOREDCREDENTIALS|census clean|one-time sweep|by a one-time|stored-data cleanup/)
    })

    it('N5. names the statuses, the parts, the enum, the CLI schema command and record entries RO-16 to RO-26', () => {
        for (const w of ['SKIPPED_RAW_CREDENTIAL', 'SKIPPED_RAW_UNREADABLE', 'MANUFACTURER_SAFETY_CLASS', 'DependencyTrackKeyCall',
            'KEY_CHECK', 'SUBMIT', 'INGEST', 'FINDINGS_RESYNC', 'rearm spec schema --kind CATALOG']) {
            expect(sub, w).toContain(w)
        }
        const named = new Set([...sub.matchAll(/RO-(\d+)/g)].map(m => Number(m[1])))
        expect([...named].sort((a, b) => a - b)).toEqual(Array.from({ length: 11 }, (_, i) => 16 + i))
    })

    it('N6. links resolve to an anchor on the page or a page heading', () => {
        const local = [...sub.matchAll(/\]\(#([\w-]+)\)/g)]
        expect(local.length).toBeGreaterThanOrEqual(1)
        for (const [, anchor] of local) expect(page, anchor).toContain('{#' + anchor + '}')
        for (const [, file, anchor] of sub.matchAll(/\]\(\.\.\/workflows\/([\w-]+)#([\w-]+)\)/g)) {
            const path = resolve(DOCS, 'workflows', file + '.md')
            expect(existsSync(path), file).toBe(true)
            const heads = readFileSync(path, 'utf8').split('\n').filter(l => /^#{1,6} /.test(l))
            const ok = heads.some(h => slug(h.replace(/^#+ /, '')) === anchor || h.includes('{#' + anchor + '}'))
            expect(ok, file + '#' + anchor).toBe(true)
        }
    })

    it('N7. holds nothing internal and is ASCII', () => {
        for (const re of [/sb1/i, /FDAW-/, /fill at release/i, /V1[01][0-9]/, /\btask \d+/i, /\bCE\b/,
            /operator, not public/i, /published schema/i, /Terraform/i]) {
            expect(sub, String(re)).not.toMatch(re)
        }
        expect(sub).toMatch(/^[\x00-\x7F]*$/)
    })

    it('N8. the FDA subsection links here from steps 2, 3, the package-URL bullet and Rollback', () => {
        expect(section.split('](#url-credentials-own-roots-2026-12)').length - 1).toBeGreaterThanOrEqual(4)
    })

    it('N9. the SPDX uploads bullet keeps RO-25 kept list and claims no login is gone', () => {
        const from = sub.indexOf('- SPDX uploads:')
        expect(from).toBeGreaterThan(-1)
        const rest = sub.slice(from + 2)
        const next = rest.search(/^ {3}- /m)
        const spdx = sub.slice(from, next < 0 ? sub.length : from + 2 + next)
        for (const w of ['Removed before conversion: the login of a URL with a scheme',
            "Kept, and so still able to reach fields the converter derives from the document (such as a component's group and name)",
            'a scheme-less login in any other purl qualifier or in free text',
            'The retained SPDX file is kept as uploaded (record entry RO-25)']) {
            expect(spdx, w).toContain(w)
        }
        expect(spdx).not.toContain('no longer carries it')
        expect(sub).not.toMatch(/no longer carries|carries no (URL )?credential|has no credentials/i)
    })

    it('N10. step 3 counts five migrations and links the FDA and Property Patterns subsections', () => {
        const s3 = step('**Database and first start.**')
        expect(s3).toContain("Two of the release's five database migrations")
        expect(s3).toContain('](#fda-premarket-workflow-2026-12)')
        expect(s3).toContain('](#property-patterns-2026-12)')
        expect(sub).not.toMatch(/four database migrations/i)
    })
})

describe('Upgrading to the release with Property Patterns', () => {
    const PP = '### Upgrading to the release with Property Patterns {#property-patterns-2026-12}'
    const at = page.indexOf(PP)
    const after = page.slice(at + PP.length)
    const end = after.search(/^### /m)
    const pp = at < 0 ? '' : PP + (end < 0 ? after : after.slice(0, end))

    it('P1. sits once inside Upgrading, first of its subsections', () => {
        expect(page.split(PP).length - 1).toBe(1)
        const upgrading = page.indexOf('\n## Upgrading\n')
        expect(upgrading).toBeGreaterThan(-1)
        expect(at).toBeGreaterThan(upgrading)
        expect(page.slice(upgrading + '\n## Upgrading\n'.length, at)).not.toMatch(/^##+ /m)
        expect(at).toBeLessThan(page.indexOf('### Upgrading to the release that gives rebom its own encryption key'))
    })

    it('P2. gives one rollback rule for the release, the one of the FDA Rollback step', () => {
        for (const w of ['five in all', 'one backup serves all of them',
            'Rollback: do not roll back below this release once it has run.',
            'restore the database backup taken before the upgrade; that loses everything written since the upgrade',
            'the Rollback step of the [FDA premarket workflow changes](#fda-premarket-workflow-2026-12)',
            'Running an older version over this release\'s data is not a supported rollback.']) expect(pp, w).toContain(w)
        expect(pp).not.toContain('There are no steps to take by hand')
        expect(pp).not.toContain('Rollback: an older version leaves')
    })

    it('P3. keeps the notification hand step and the Property Patterns and repository property effects as additions', () => {
        for (const w of ['remove Feature set membership changed from every notification subscription and from every team\'s excluded notification types',
            'Then stop the backend and, before an older version starts, delete the events of that type with their deliveries and read marks, in one transaction',
            'BEGIN;', 'COMMIT;', 'write down the Property Patterns of your Feature Sets and delete them',
            'A `rearm syncgithubproperties` run against an older version writes nothing',
            '`rearm setproperties` against an older version writes nothing and reports that the server does not support setting repository properties from CI',
            'The `CI_KEY` and `CI_FEDERATED` sets come back with each pipeline\'s next run after upgrading again.']) expect(pp, w).toContain(w)
        expect(pp.split("'FEATURE_SET_MEMBERSHIP_CHANGED'").length - 1).toBe(3)
        expect(pp.indexOf('Notifications.')).toBeGreaterThan(pp.indexOf('Rollback: do not roll back'))
    })

    it('P4. links resolve to an anchor on the page or a page heading', () => {
        const local = [...pp.matchAll(/\]\(#([\w-]+)\)/g)]
        expect(local.length).toBeGreaterThanOrEqual(3)
        for (const [, anchor] of local) expect(page, anchor).toContain('{#' + anchor + '}')
        const pages = [...pp.matchAll(/\]\(\.\.\/workflows\/([\w-]+)#([\w-]+)\)/g)]
        expect(pages.length).toBeGreaterThanOrEqual(1)
        for (const [, file, anchor] of pages) {
            const path = resolve(DOCS, 'workflows', file + '.md')
            expect(existsSync(path), file).toBe(true)
            const heads = readFileSync(path, 'utf8').split('\n').filter(l => /^#{1,6} /.test(l))
            const ok = heads.some(h => slug(h.replace(/^#+ /, '')) === anchor || h.includes('{#' + anchor + '}'))
            expect(ok, file + '#' + anchor).toBe(true)
        }
    })

    it('P5. holds nothing internal and is ASCII', () => {
        for (const re of [/FDAW-/, /[A-Z]{3,}-\d+/, /V1[0-9][0-9]/, /\bCE\b/, /\{\{/]) {
            expect(pp, String(re)).not.toMatch(re)
        }
        expect(pp).toMatch(/^[\x00-\x7F]*$/)
    })
})
