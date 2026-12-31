// FDAW-122 row 6: the documentation of the package downloads says what the page says and does. It pins the
// verify line in its general form (the README of each zip holds the line made for that zip), the page's own
// sentences and labels word for word, and the lines of the two pages that this task made true again.
import { describe, expect, it, vi } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn() }))

import {
    DOWNLOAD_BUSY, DOWNLOAD_CANNOT_REBUILD, DOWNLOAD_DRAFT_FORBIDDEN, DOWNLOAD_FORBIDDEN, DOWNLOAD_INTERRUPTED, DOWNLOAD_NOT_AS_RECORDED,
    DOWNLOAD_RATE_LIMITED, DOWNLOAD_SIGNED_OUT, DOWNLOAD_UNAVAILABLE, DOWNLOAD_VERSION_NOT_FOUND, PACKAGE_DOWNLOAD_SUFFIX,
    draftZipUrl, packageDownloadProblem, packageZipUrl, recordOfReviewUrl,
} from './packageDownloads'
import { NOT_PRINTABLE, PRINT_BUTTON } from './documentPrint'
import { bannedWordsIn } from './bannedWords'
import { DOWNLOAD_TYPE_LABELS } from './downloadLog'
import { READINESS_CHANGED_TAG, READINESS_STALE_REBUILDING_TAG, READINESS_STALE_FAILED_TAG, STALE_COUNT_NOTE, draftStaleBanner } from './submissionDrafts'

const doc = (f: string): string => readFileSync(resolve(__dirname, '../../../documentation_site/docs/workflows', f), 'utf8')
const page = doc('regulatory-packages.md')
const exporting = doc('exporting-compliance-artifacts.md')
// FDAW-385 3.6: S1, the one sentence about a failed classification step, and E1, the export page's row
const FAILED_STEP = 'If ReARM cannot read or apply the classifications, nothing is left out and the server logs an error: a JSON export that was not asked to include these components '
    + 'then carries the property reliza:export:devClassificationUnavailable (one that was asked to include them carries no such record), '
    + 'a TEA publication is refused, and an FDA package draft built that way cannot be finalized until a rebuild can read and apply them.'
const FAILED_STEP_EXPORT = "If ReARM cannot read or apply your organization's classifications, nothing is left out and the server logs an error: the export lists these components, and the suppliers, licences and descriptions set in ReARM can be missing from it."
    + " With this switch off, the file says so: a JSON export carries the property reliza:export:devClassificationUnavailable and records no count, and an EXCEL export has a line on its About sheet; a CSV export and the score carry no record."
    + " With this switch on, no export says so, although the same values can be missing."
const section = (text: string, heading: string): string => {
    const from = text.indexOf('\n' + heading + '\n')
    expect(from, heading).toBeGreaterThan(-1)
    const next = text.slice(from + 1).search(/\n#{2,3} /)
    return next < 0 ? text.slice(from) : text.slice(from, from + 1 + next)
}

// The line of FDAW-118 3.5 as the Final zip's README holds it since FDAW-119, for a zip with files under fda/.
const VERIFY_LINE = '( cd internal && LC_ALL=C sha256sum -c manifest.sha256 ) && find fda internal -type f ! -path internal/manifest.json'
    + ' ! -path internal/README.txt ! -path internal/manifest.sha256 ! -path internal/record-of-review.html ! -path internal/record-of-review.json'
    + ' ! -path internal/zip-index.json -exec sha256sum {} + | while read -r h f; do if grep -qiF "\\"value\\":\\"$h\\"" internal/manifest.json;'
    + ' then echo "OK      $f"; else echo "FAILED  $f"; fi; done'
const U = '<submission uuid>'

describe('documentation: regulatory package downloads (FDAW-122)', () => {
    it('(a) the five sections are there, in this order, between the part downloads and the permissions', () => {
        const headings = [...page.matchAll(/^### (.+)$/gm)].map(m => m[1])
        const at = headings.indexOf('Downloading the documents')
        expect(headings.slice(at, at + 7)).toEqual(['Downloading the documents', 'Downloading a version as one zip', 'The record of review',
            'Downloading a draft as a zip', 'Checking a downloaded zip', 'Printing the statement and the summary', 'Permissions'])
    })

    it('(b) the verify line is on the page once, alone in a code block, with the three conditions of a pass', () => {
        const s = section(page, '### Checking a downloaded zip')
        expect(s).toContain('\n```\n' + VERIFY_LINE + '\n```\n')
        expect(page.split('sha256sum -c manifest.sha256').length - 1).toBe(1)
        expect(s).toContain('1. The first line printed is `manifest.json: OK`.')
        expect(s).toContain('2. The sha256 in `internal/manifest.sha256` equals the manifest sha256 ReARM shows for this package version')
        expect(s).toContain('3. Each file of `fda/`, and each file of `internal/` other than the six the line leaves out, has a line that starts with `OK`, and no line starts with `FAILED`.')
        expect((VERIFY_LINE.match(/ ! -path /g) ?? []).length).toBe(6)
        expect(s).toContain("`find: 'fda': No such file or directory`")
        expect(s).toContain('Prefer the line of the README of the zip you hold')
        expect(s).toContain('A draft zip has no manifest and no such line.')
        expect(s).toContain('the line compares content, not names')
    })

    it('(c) the four routes are the ones the page calls', () => {
        const shape = (url: string) => url.replace(/[0-9a-f]{8}-[0-9a-f-]{27}/, 'UUID').replace('/version/7/', '/version/<version number>/')
        const id = '11111111-1111-4111-8111-111111111111'
        const want = (what: string, url: string) => 'GET <your ReARM URL>' + shape(url).replace('UUID', what)
        expect(section(page, '### Downloading a version as one zip')).toContain('\n' + want(U, packageZipUrl(id, 7)) + '\n')
        const record = section(page, '### The record of review')
        expect(record).toContain('\n' + want(U, recordOfReviewUrl(id, 7, 'html')) + '\n')
        expect(record).toContain('\n' + want(U, recordOfReviewUrl(id, 7, 'json')) + '\n')
        expect(section(page, '### Downloading a draft as a zip')).toContain('\n' + want('<draft uuid>', draftZipUrl(id)) + '\n')
    })

    it('(d) the buttons and the refusal sentences are quoted as the page writes them', () => {
        const zip = section(page, '### Downloading a version as one zip')
        expect(zip).toContain('**Download zip**')
        // every sentence whole, as the page says it for a zip
        const says = (f: any) => packageDownloadProblem('zip', f)
        expect(zip).toContain('| `401` | ' + says({ status: 401 }) + ' |')
        expect(says({ status: 401 })).toBe(DOWNLOAD_SIGNED_OUT)
        expect(zip).toContain('| `403` | ' + says({ status: 403 }) + ' |')
        expect(says({ status: 403 })).toBe(DOWNLOAD_FORBIDDEN)
        expect(zip).toContain('| `404` | ' + says({ status: 404 }) + ' |')
        expect(says({ status: 404 })).toBe(DOWNLOAD_VERSION_NOT_FOUND)
        expect(zip).toContain('| `409` | ' + DOWNLOAD_NOT_AS_RECORDED + "(then the server's sentence, which names at most one file of the zip) |")
        expect(zip).toContain('| `429` | ' + says({ status: 429, retryAfter: '30' }) + " (the number is the server's) |")
        expect(says({ status: 429, retryAfter: '30' })).toBe(DOWNLOAD_RATE_LIMITED + '30 seconds.')
        expect(zip).toContain('| `503` with `Retry-After` | ' + says({ status: 503, retryAfter: '30' }) + ' |')
        expect(says({ status: 503, retryAfter: '30' })).toBe(DOWNLOAD_BUSY + '30 seconds.')
        expect(zip).toContain('| `503` without `Retry-After` | ' + says({ status: 503 }) + ' |')
        expect(says({ status: 503 })).toBe(DOWNLOAD_UNAVAILABLE)
        expect(zip).toContain('| any other status | ' + says({ status: 500 }) + ' (with the status that came) |')
        expect(zip).toContain('"' + DOWNLOAD_INTERRUPTED + '"')
        expect(zip).toContain('The page does not try again by itself')
        expect(zip).toContain('a second zip of your organization is refused at once while one is being made or sent')
        expect(zip).toContain('there is no route for an API key')
        const record = section(page, '### The record of review')
        expect(record).toContain('**Record of review (HTML)** and **Record of review (JSON)**')
        expect(record).toContain('It names people, with their e-mail')
        // an export has no 409 and no turn to wait for: the page says so, in the sentence the page says
        expect(record).toContain('every `503` of an export reads "' + packageDownloadProblem('record-html', { status: 503, retryAfter: '30' }) + '"')
        expect(packageDownloadProblem('record-json', { status: 503, retryAfter: '30' })).toBe(DOWNLOAD_UNAVAILABLE)
        const draft = section(page, '### Downloading a draft as a zip')
        expect(draft).toContain('**Download draft zip**')
        expect(draft).toContain('ends with `' + PACKAGE_DOWNLOAD_SUFFIX['draft-zip'] + '`')
        expect(draft).toContain('A file downloaded from the contents table of the draft card is the stored file, without a draft mark')
        expect(draft).toContain('Where that sentence says to rebuild the draft, a member without write access also reads "' + DOWNLOAD_CANNOT_REBUILD.trim() + '"')
        expect(draft).not.toContain('A rebuild needs write access. ')
        expect(draft).toContain('the card says "' + packageDownloadProblem('draft-zip', { status: 403 }) + '"')
        expect(packageDownloadProblem('draft-zip', { status: 403 })).toBe(DOWNLOAD_DRAFT_FORBIDDEN)
        const print = section(page, '### Printing the statement and the summary')
        expect(print).toContain('**' + PRINT_BUTTON + '**')
        expect(print).toContain('A PDF made this way is made by your browser, not by ReARM: it is not a part of the package, it has no sha256 in the manifest')
        expect(print).toContain('The draft card has no print button')
        expect(print).toContain('it says "' + NOT_PRINTABLE + '"')
        expect(print).toContain('without the Artifact Download function, "' + packageDownloadProblem('part', { status: 403 }) + '"')
    })

    it('(e) the lines this task made false are gone, here and on the export page', () => {
        expect(page).not.toContain('a PDF rendering is not planned')
        expect(page).toContain('ReARM renders no PDF.')
        // FDAW-17 3.10a: the summary prints too
        expect(page).toContain('- **PDF rendering of the addendum, the statement and the summary by ReARM.** Not planned, by operator decision.')
        // FDAW-21 3.6 items 6 to 8: every printable HTML document of a version
        expect(page).toContain('| Download the zip of a version, a draft zip or the record of review; print an HTML document of a version | The Artifact Download function')
        expect(page).not.toContain('print the statement or the summary |')
        expect(page).toContain('The package page offers the browser\'s print dialog for the statement, the summary, the cover summary, the justification for missing SBOM information and the SBOM methods statement of a version')
        expect(page).toContain('The package page can hand each of these documents of a version to the browser\'s print dialog')
        // FDAW-21 3.6 items 1 and 2 (F-11, F-12)
        expect(page).toContain('Not in it: the free text of an end-of-support unknown, milestone notes, the origin and the recorded name and version of a vendored component, and the properties ReARM derives from these values.')
        expect(page).toContain('licence expressions the merge dropped in favour of the licence kept (reliza:license:dropped), and uploaded roots it folded into a release\'s component (reliza:export:foldedRoot)')
        // FDAW-24 3.10 (F-6): the sentence names the version switcher now
        expect(page).toContain('the version switcher (pick a version to see its files, its zip and record of review to download, its manifest')
        const log = section(exporting, '## Download Log')
        expect(log).not.toContain('records SBOM, VDR, and VEX download events')
        expect(log).not.toContain('only records server-side exports from the Release view')
        expect(log).not.toMatch(/`[A-Z]+_(EXPORT|DOWNLOAD)`/)
        for (const label of Object.values(DOWNLOAD_TYPE_LABELS)) expect(log, label).toContain(label)
        expect(log).toContain('are each recorded before the first byte is sent')
    })

    it('(f) the two pages are ASCII where this task wrote, with LF line ends and no tab', () => {
        for (const h of ['### Downloading a version as one zip', '### The record of review', '### Downloading a draft as a zip',
            '### Checking a downloaded zip', '### Printing the statement and the summary', '### The manifest']) {
            // eslint-disable-next-line no-control-regex
            expect(section(page, h), h).toMatch(/^[\x0a\x20-\x7e]+$/)
        }
    })
})

// FDAW-214 R-1 (T-17, design round 2) and R-2 (T-20): the insert-only paragraph word for word, with no trigger, and the
// switched-off refusal quoting the server's new Settings path.
describe('documentation: the insert-only paragraph and the switched-off refusal (FDAW-214)', () => {
    const R1 = 'Package versions and every submission act (on a draft or on a version) are insert-only in ReARM: the application '
        + "adds them and never updates or deletes one, except the one-time fill of a version's reserved signature slot, which "
        + "nothing writes today. The application never updates an audit row of a submission; the operator's audit rotation can "
        + 'move older audit rows out of the live database. The database does not enforce any of this: protecting the database '
        + "and its backups is the operator's."

    it('R-1: Notifications and audit holds the paragraph word for word, after the History sentence, and no trigger', () => {
        const s = section(page, '### Notifications and audit')
        expect(s).toContain('Every act is a History row and an audit record. See [Notifications](../configure/notifications).\n\n'
            + R1 + '\n')
        expect(s).not.toContain('Other audit rows')
        expect(s.toLowerCase()).not.toContain('trigger')
    })

    it('R-1: What a submission is says a version is never updated or deleted by the application, and names no trigger', () => {
        const s = section(page, '### What a submission is')
        expect(s).toContain('never updated or deleted by the application')
        expect(s.toLowerCase()).not.toContain('trigger')
    })

    it('R-2: Switching FDA premarket on quotes the refusal with Admin Settings and drops the old parenthesis', () => {
        const s = section(page, '## Switching FDA premarket on (preview)')
        expect(s).toContain('"FDA premarket (preview) is switched off for this organization. An organization administrator can '
            + 'switch it on under Organization Settings > Admin Settings > Regulatory."')
        expect(s).not.toContain("(The second sentence is the server's")
        expect(s).not.toContain('switch it on under Organization Settings > Regulatory')
    })
})

// FDAW-24 row 18 (3.10, F-6): the package page and the organization list are documented, and the sentences this task
// made false are gone.
describe('documentation: the package page and the organization list (FDAW-24)', () => {
    it('the section is there with the package address, the switcher, Attached documents and the readable-only list', () => {
        const s = section(page, '### The package page and the organization list')
        expect(s).toContain('/release/show/<release uuid>?tab=regulatory&kind=FDA_PREMARKET&version=2')
        expect(s).toContain('**version switcher**')
        // FDAW-316 3.4: "(current)" is named for what it is, and the page says where it opens and what a Finalize does
        expect(s).toContain('"(on file with FDA)"')
        expect(s).toContain('a Finalize moves the page to the version it wrote')
        expect(s).not.toContain('marked "(current)"')
        expect(s).toContain('**Attached documents**')
        expect(s).toContain('"No attached documents in this version"')
        expect(s).toContain('It lists only packages of components you can read')
        expect(s).toContain('regulatory submissions are a ReARM Pro feature')
    })

    it('F-6: no sentence says there is no organization list; the API list names the two new fields; the timeline lists every act', () => {
        expect(page).not.toContain('There is no organization-level list of submissions')
        expect(page).not.toContain('An organization-level submission view')
        const api = section(page, '### Submissions in the API')
        expect(api).toContain('`submissionsOfOrg(org, kind, limit, offset)`')
        expect(api).toContain('`Release.discardedDrafts`')
        expect(page).toContain('the **timeline** lists every act of the package')
        expect(page).not.toContain('the **timeline** lists its sent, FDA number')
    })

    it('FDAW-317: the organization list says the sent day and the FDA number name an earlier version', () => {
        const s = section(page, '### The package page and the organization list')
        expect(s).toContain('The sent day shows only while a version is sent.')
        expect(s).toContain('for example "2026-12-16 (v1)" and "K263140 (v1)"')
        expect(s).toContain('for example "K263140 (v1, withdrawn)"')
    })

    it('FDAW-306: the timeline sentence says the Finalize line carries the second confirmation', () => {
        expect(page).toContain('"Finalized: v2 (second confirmation)"')
        expect(page).toContain('the Confirm line is the first confirmation')
    })

    it('the new copy uses none of the words FDAW-214 keeps out', () => {
        const s = section(page, '### The package page and the organization list')
        for (const w of ['signed', 'approved', 'authorized', 'Sign', 'critical', 'Known unacceptable', 'reportable']) {
            expect([w, s.includes(w)]).toEqual([w, false])
        }
    })
})

// FDAW-318 (architecture round 2, case 11): the file table says it names the files as the zip does, and the manifest
// section shows the version 2 manifest the code writes, the release SBOM REFERENCED under its stored name, no size.
describe('documentation: the zip names on the package page and the manifest example (FDAW-318)', () => {
    it('the zip section says the file table names each file as the zip does, with its size', () => {
        expect(section(page, '### Downloading a version as one zip'))
            .toContain('names each generated file, and the release SBOM, as the zip names it (without its folder), with its size')
    })

    it('the manifest example is version 2, its keys in order, the release SBOM referenced with no size', () => {
        const s = section(page, '### The manifest')
        expect(s).not.toContain('"manifestVersion": 1')
        const block = s.match(/```json\n([\s\S]*?)\n```/)
        expect(block).not.toBeNull()
        const manifest = JSON.parse(block![1])
        expect(manifest.manifestVersion).toBe(2)
        expect(Object.keys(manifest)).toEqual(['manifestVersion', 'submission', 'version', 'kind', 'createdDate', 'createdBy',
            'reason', 'organization', 'organizationName', 'component', 'componentName', 'componentType', 'release',
            'releaseVersion', 'releaseIdentifiers', 'settings', 'sbomProfile', 'releaseSbom', 'build', 'confirmations',
            'checkSummary', 'newVersionReason', 'parts'])
        const aggregate = manifest.parts.find((p: any) => p.part === 'AGGREGATE_SBOM')
        expect(aggregate.outcome).toBe('REFERENCED')
        expect('size' in aggregate).toBe(false)
        expect(aggregate.fileName).toMatch(/-tea-aggregate\.cdx\.json$/)
        expect(Object.keys(aggregate)).toEqual(['part', 'requirement', 'outcome', 'artifact', 'artifactVersion', 'fileName',
            'mediaType', 'digests', 'documentSerial', 'documentVersion'])
        for (const p of manifest.parts.filter((e: any) => 'size' in e)) expect([p.part, p.outcome]).toEqual([p.part, 'PRODUCED'])
    })

    // FDAW-318 round 2 (T-1): FDAW-21 merged first, so the example carries METHODS_STATEMENT and OVERLAY_SNAPSHOT too.
    it('the manifest example lists every part of the parts table in its order, each PRODUCED file with its suffix and media type', () => {
        const rows = section(page, '## Package kinds and parts').split('\n')
            .map(l => l.match(/^\| `([A-Z_]+)` \| `[A-Z]+` \| `[A-Z]+` \| ([^|]+) \| ([^|]+) \|/))
            .filter((m): m is RegExpMatchArray => m !== null)
            .map(m => ({ part: m[1], suffixes: [...m[2].matchAll(/`([^`]+)`/g)].map(x => x[1]),
                mediaTypes: [...m[3].matchAll(/`([^`]+)`/g)].map(x => x[1]) }))
        expect(rows.map(r => r.part)).toEqual(['AGGREGATE_SBOM', 'VDR', 'VEX', 'VULNERABILITY_ASSESSMENT', 'NARRATIVE',
            'SUPPORT_ADDENDUM', 'MISSING_INFORMATION', 'METHODS_STATEMENT', 'DEVICE_SUPPORT_STATEMENT', 'RAW_ARTIFACTS',
            'CHECK_REPORT', 'OVERLAY_SNAPSHOT', 'SAFETY_VIEW', 'SAFETY_IMPACT_REPORT', 'MANUFACTURER_SAFETY_CLASS']) // FDAW-228: the safety view; FDAW-267: the Safety impact report; FDAW-456: the manufacturer safety class last
        const manifest = JSON.parse(section(page, '### The manifest').match(/```json\n([\s\S]*?)\n```/)![1])
        const order = manifest.parts.map((p: any) => p.part).filter((p: string, i: number, a: string[]) => i === 0 || a[i - 1] !== p)
        expect(order).toEqual(rows.map(r => r.part))
        for (const p of manifest.parts.filter((e: any) => e.outcome === 'PRODUCED')) {
            const row = rows.find(r => r.part === p.part)!
            expect(row.suffixes.some(x => p.fileName === 'Widget-Pro-1.2.0-rc1-fda-premarket-v1-' + x)).toBe(true)
            expect(row.mediaTypes).toContain(p.mediaType)
            expect(Object.keys(p)).toEqual(['part', 'requirement', 'outcome', 'artifact', 'artifactVersion', 'fileName',
                'mediaType', 'size', 'digests', ...('documentSerial' in p ? ['documentSerial', 'documentVersion'] : [])])
        }
    })
})

// FDAW-334: the texts that later tasks made false, made true again (merge gate (c)).
// FDAW-456 4.3 item 16: the manufacturer safety class part, and the supplier page no longer says the class is in no package.
describe('documentation: the manufacturer safety class part (FDAW-456)', () => {
    it('the parts table holds the MANUFACTURER_SAFETY_CLASS row word for word', () => {
        expect(page).toContain("| `MANUFACTURER_SAFETY_CLASS` | `REQUIRED` | `INCLUDE` | `safety-class.json` | `application/json` | The manufacturer-assigned safety class, in `internal/`: for each scheme, the class current for the component or product of the package when it is built, and when it was declared; an empty list when none was declared. Not in it: the reason, the risk file reference, who declared it, earlier declarations and the classes of a product's components. A Final version's file is the class at its Finalize: a declaration after the build makes the draft read as changed (Rebuild first) |")
    })
    it('the supplier safety levels page says an FDA premarket package keeps the class, not that no package holds it', () => {
        const supplier = doc('supplier-safety-levels.md')
        expect(supplier).not.toContain('not included in finalized packages or exports')
        expect(supplier).toContain('it is not recorded with a release; an FDA premarket package keeps the class current when it was built (see [Regulatory packages](./regulatory-packages)).')
    })
})

describe('documentation: texts made true again (FDAW-334)', () => {
    const docs = '../../../documentation_site/docs/'
    const read = (rel: string): string => readFileSync(resolve(__dirname, docs + rel), 'utf8')
    const permissions = read('configure/user-and-user-group-permissions.md')
    const vex = doc('importing-vex.md')
    const scoring = doc('sbom-scoring.md')
    const fdaSupport = doc('fda-validation-support.md')
    const attestation = doc('sbom-support-attestation.md')
    const nodes = section(exporting, '### What the nodes ReARM makes carry')
    const internal = section(exporting, '### Include internal metadata')
    const flat = (s: string): string => s.replace(/\s+/g, ' ')

    it('(a) the draft card readiness sentence covers rule set 11', () => {
        const at = page.indexOf('- **Readiness** is checked at each rebuild')
        expect(at).toBeGreaterThan(-1)
        const line = page.slice(at, page.indexOf('\n', at))
        expect(line).toContain('organization-wide assessments confirmed for this release and a vulnerability scan run on an SBOM of each release, which must be fixed')
        expect(line).toContain('and uncontrolled risks in this release, which are for review')
    })

    it('(b) the missing-information entry names the registry hashes', () => {
        const row = page.split('\n').find(l => l.startsWith('| `MISSING_INFORMATION`')) as string
        expect(row).toContain('hashes ReARM added from a package registry')
        const para = page.split('\n').find(l => l.startsWith('The "Justification for missing SBOM information"')) as string
        expect(para).toContain('Hashes added from package registries')
    })

    it('(c) the export page says what the merge and the export change', () => {
        expect(exporting).not.toContain('never replaces uploaded data')
        expect(exporting).not.toContain('with these exceptions')
        const n = flat(nodes)
        for (const s of ['Among other things', 'replaces the one the SBOM states', 'fills only an empty one', '[Include internal metadata](#include-internal-metadata)']) {
            expect(n).toContain(s)
        }
        expect(exporting).not.toContain('Build-machine paths in particular are not removed')
        expect(exporting).not.toContain('leaves those three sections out')
        expect(flat(exporting)).toContain('Build-machine paths are not all removed')
        expect(exporting).not.toContain('credentials written into URLs')
        expect(n).toContain("A token in a URL's query or path")
        expect(n).toContain('remove secrets from an SBOM before you upload it')
    })

    it('(d) the internal metadata section names all 22 document records', () => {
        const names = [
            'reliza:export:fileComponentsExcluded', 'reliza:export:danglingRefsDropped', 'reliza:sbom:missing',
            'reliza:export:componentsWithoutSbom', 'reliza:license:dropped', 'reliza:export:foldedRoot',
            'reliza:export:dependenciesInferred', 'reliza:export:signed', 'reliza:export:unsignedReason',
            'reliza:export:signatureKeyId', 'reliza:displayedVersion', 'reliza:export:devClassifiedExcluded',
            'reliza:export:devClassifiedIncluded', 'reliza:export:devComponentsExcluded', 'reliza:export:excludedScopeDropped',
            'reliza:export:personalDataStripped', 'reliza:export:localPathsStripped', 'reliza:export:credentialsStripped',
            'reliza:export:orphanComponentsLinked', 'reliza:export:optionalScopeDropped',
            'reliza:export:devClassificationUnavailable', 'reliza:export:containmentDependsOn',
        ]
        expect(new Set(names).size).toBe(22)
        for (const name of names) {
            expect(internal, name).toContain(name)
        }
        expect(exporting).not.toContain('no other `reliza:` property remains')
    })

    it('(e) the VEX import page lists the uncontrolled risk guard and what an exploitable finding needs', () => {
        const step = flat(vex.slice(vex.indexOf('2. **Resolve verdict**'), vex.indexOf('\n', vex.indexOf('2. **Resolve verdict**'))))
        expect(step).toContain('same-scope conflict guards; the uncontrolled risk guard')
        expect(step.indexOf('the uncontrolled risk guard')).toBeLessThan(step.indexOf('a missing severity'))
        expect(step).toContain('instead of an uncontrolled risk for a release that lists the finding')
        expect(vex).not.toContain('a change of which analysis answers for a finding)')
        expect(vex).toContain('a response, recommendation or workaround')
        expect(vex).toContain('an update plan')
        expect(vex).toContain('a known exploited (KEV) finding also needs an explanation')
    })

    it('(f) the lists of package acts name Edit documentation level', () => {
        expect(permissions).toContain('Change reason, Edit documentation level')
        expect(page).toContain('Change reason, Edit documentation level')
        expect(page).toContain('change reason, edit documentation level')
        expect(permissions).not.toMatch(/change documentation level/i)
        expect(page).not.toMatch(/change documentation level/i)
        expect(section(page, '### Submissions in the API')).toContain('`changeDraftReason(draft, expectedRevision, reasonCategory, reasonText)`')
    })

    it('(g) the FDA check is called fda-premarket', () => {
        for (const t of [scoring, fdaSupport]) {
            expect(t).not.toContain('the `fda` profile')
            expect(t).not.toContain('[`fda` checker rules]')
        }
        expect(scoring).toContain('runs the `fda-premarket` profile')
    })

    it('(h) where DEV components go is one phrasing', () => {
        const row = exporting.split('\n').find(l => l.startsWith('| **Include components classified Dev**')) as string
        const bullet = attestation.split('\n').find(l => l.includes('is left out of the release SBOM ReARM merges')) as string
        for (const t of [row, bullet]) {
            expect(t).toContain('the SBOM of TEA publications and regulatory packages')
            expect(t).toContain("also a regulatory package's VDR part")
        }
        expect(exporting).not.toContain('regulatory packages always leave them out')
        expect(attestation).not.toContain('regulatory packages always leave them out')
    })

    it('(h2) round 4: whatever the request asks, and the failed-read sentence', () => {
        const row = exporting.split('\n').find(l => l.startsWith('| **Include components classified Dev**')) as string
        const bullet = attestation.split('\n').find(l => l.includes('is left out of the release SBOM ReARM merges')) as string
        expect(row).toContain('whatever this switch says')
        expect(row).toContain(FAILED_STEP_EXPORT)
        expect(bullet).toContain(FAILED_STEP)
        expect(exporting).not.toContain('always out of the SBOM')
        expect(attestation).not.toContain('always out of the SBOM')
    })

    it('(h2) the root cyclonedx-taxonomy.md row of devClassifiedExcluded', () => {
        const file = readFileSync(resolve(__dirname, '../../../cyclonedx-taxonomy.md'), 'utf8')
        const row = file.split('\n').find(l => l.startsWith('| `reliza:export:devClassifiedExcluded`')) as string
        expect(row).toBeDefined()
        expect(row).toContain('the SBOM of TEA publications and FDA packages leaves them out whatever the request asks')
        expect(row).toContain("also a package's VDR part")
        expect(row).toContain('If ReARM cannot read or apply the classifications, nothing is left out, this property is absent and the server logs an error; devClassificationUnavailable is then written, unless the export asked to include these components.')
        expect(row).not.toContain('always do')
        expect(row).not.toContain('always out of')
        expect(file).not.toContain('TEA publications and FDA packages always do')
    })

    it("(h3) FDAW-379: the Gaps view's Dev line", () => {
        const line = attestation.split('\n').find(l => l.startsWith('Components classified Dev are counted on their own line.')) as string
        expect(line).toBeDefined()
        expect(line).toContain('out of the SBOM of TEA publications and FDA packages whatever the request asks')
        expect(line).toContain("the VDR (also a package's VDR part) and the single-artifact download list them")
        expect(line).toContain(FAILED_STEP)
        expect(attestation).not.toContain('left out of the FDA package')
    })

    it('FDAW-385: the taxonomy rows of devClassifiedIncluded and devClassificationUnavailable', () => {
        const rows = readFileSync(resolve(__dirname, '../../../cyclonedx-taxonomy.md'), 'utf8').split('\n')
        const included = rows.findIndex(l => l.startsWith('| `reliza:export:devClassifiedIncluded`'))
        expect(rows[included]).toContain('absent when none is, or when ReARM cannot read the classifications')
        const row = rows[included + 1]
        expect(row.startsWith('| `reliza:export:devClassificationUnavailable` | Written by ReARM into metadata.properties, value true')).toBe(true)
        expect(row).toContain('for a release SBOM that was not asked to include components classified as development tools')
        expect(row).toContain('Not written when the export asked to include such components, although that export can lack the same values')
        expect(row).toContain('A copy in an uploaded SBOM is not carried into a release SBOM')
    })

    it('FDAW-385: the draft card, the refusals and the TEA gates say what a failed classification step does', () => {
        expect(page).toContain('- **A build without the component classifications** shows a warning on the card.')
        expect(page).toContain('The warning does not turn Confirm off; Finalize is refused. Rebuild the draft, after returning it to editing when it awaits confirmation. A rebuild made while the cause lasts is marked again.')
        expect(page).toContain('Finalize while the build was made without the component classifications')
        expect(page).toContain('"values not compared" when the previous version or this build has no value snapshot, when this version of ReARM does not read the previous version\'s, or when ReARM could not read or apply the component classifications for this build')
        const rebuildFirst = page.split('\n').find(l => l.startsWith('| `REBUILD_FIRST` |')) as string
        expect(rebuildFirst).toContain('Rebuild first: ReARM could not read or apply the component classifications when it made this build, so its SBOM can list components classified Dev.')
        const tea = readFileSync(resolve(__dirname, '../../../documentation_site/docs/tea/index.md'), 'utf8')
        expect(section(tea, '### Gates')).toContain("- ReARM cannot read or apply the organization's component classifications, so the aggregated SBOM could list components classified Dev (`GENERATION_FAILED`): nothing is published; publish again, and if it fails again contact your ReARM administrator.")
    })

    it('FDAW-402: the docs say what Cancel v<n> and Record as sent do, and that neither can be undone', () => {
        const s = section(page, '### Drafting, finalizing, sending, cancelling')
        for (const want of ['**Cancel v&lt;n&gt;**', 'It cannot be undone: the version can no longer be recorded as sent',
            'turns the Final version `CANCELLED`',
            'Before it sends, Cancel reads the submission again: if the latest version, its state or the Sent version changed since the page was read',
            'Other changes, such as a new FDA number or a timeline entry, do not stop it.',
            'In a rare race, a version finalized between that check and the cancellation is the one cancelled, and the message after Cancel names it.',
            'Recording as sent cannot be undone']) expect(s, want).toContain(want)
        expect(s).not.toContain('If the submission changed since the page was read')
        expect(s).not.toContain('turns that version')
        // VitePress compiles markdown as a Vue template: a raw <n> is an unclosed element and breaks docs:build
        expect(s).not.toContain('Cancel v<n>')
        const walkthrough = doc('fda-premarket-walkthrough.md')
        expect(walkthrough).toContain('**Cancel v&lt;n&gt;** (with a reason) turns the Final version Cancelled;')
        expect(walkthrough).not.toContain('turns that Final version')
        expect(walkthrough).not.toContain('Cancel v<n>')
    })

    it('FDAW-367: the product tab line says the last act names its version, placeholders escaped', () => {
        const s = section(page, '### Where they appear')
        expect(s).toContain('The last act reads "&lt;act&gt; on &lt;time&gt;" on this tab and "&lt;act&gt; on &lt;time&gt; by &lt;name&gt;" on the release page')
        expect(s).toContain('for example "Withdrawn (v1) on 2026-12-18 10:46 UTC" next to v2 when v1 was withdrawn while v2 is Final.')
        // VitePress compiles markdown as a Vue template: a raw <act> is an unclosed element and breaks docs:build
        for (const raw of ['<act>', '<time>', '<name>']) expect(s, raw).not.toContain(raw)
    })
})

describe('documentation: the draft banner bullet (FDAW-401)', () => {
    const DOCS_TEXT = "The count is of changes since the build and the list is of the kinds of input that differ from it, so they can differ: "
        + "one input can carry several changes (Assign suppliers counts one per component), and an input can be listed without being counted, "
        + "for example a variant's outbound deliverables, or findings after a catalog update. "
        + 'The banner then says how many inputs, for example "6 changes since this build, in 2 inputs". '
        + 'While a rebuild is requested or running, the readiness rows are greyed and each is tagged "Rebuilding"; '
        + 'after a failed rebuild they are tagged "Not rechecked". '
        + 'Either way they are of the earlier build and may not show changes made since.'
    it('the banner bullet explains the count against the list and the stale rows', () => {
        const bullet = page.split('\n').find(l => l.startsWith('- **The banner** says')) as string
        expect(bullet).toBeDefined()
        expect(bullet).toContain('never the identifiers behind them. ' + DOCS_TEXT)
        expect(bullet).toContain('tagged "' + READINESS_STALE_REBUILDING_TAG + '"')
        expect(bullet).toContain('tagged "' + READINESS_STALE_FAILED_TAG + '"')
        const t = draftStaleBanner({ build: { builtAt: '2026-11-13T06:07:08.123Z' },
            changesSinceBuild: { count: 6, fingerprintEqual: false, movedLines: ['doclevel:x', 'overlay:pkg:npm/a@1'] } }).text
        expect(t).toBe('6 changes since this build, in 2 inputs:')
        expect(bullet).toContain('"' + t.slice(0, -1) + '"')
        for (const f of [
            'The count is of changes since the build and the list is of the kinds of input that differ from it',
            'Assign suppliers counts one per component',
            "be listed without being counted, for example a variant's outbound deliverables, or findings after a catalog update",
        ]) {
            expect(bullet).toContain(f)
            expect(STALE_COUNT_NOTE).toContain(f)
        }
        for (const x of ['The count is of saved edits', 'Each saved edit counts as one change', 'count once per save', 'however often they were saved']) {
            expect(page).not.toContain(x)
        }
        expect(STALE_COUNT_NOTE).not.toContain('per save')
    })
    it('FDAW-537: the bullet says open must-fix rows are tagged Changed after a change, never fixed', () => {
        const bullet = page.split('\n').find(l => l.startsWith('- **The banner** says')) as string
        expect(bullet).toContain('After a change, until the draft is rebuilt, each open "Must fix" row keeps its red tag and is also tagged "Changed, rebuild to update", whichever input the change was to: the tag does not say the item is fixed, only the rebuild checks it again.')
        expect(bullet).toContain('tagged "' + READINESS_CHANGED_TAG + '"')
    })
})

// FDAW-489 4.3 item 7, 4.4 item 11b and 4.7 item 19: one name for the supplier action, the attest button's count, and
// federated identities on the pages that name who reads submissions and downloads package parts by API.
describe('FDAW-489: one name, the attest count and federated identities', () => {
    const ascii = /^[\x20-\x7e]*$/
    const lineWith = (text: string, s: string): string => text.split('\n').find(l => l.includes(s)) as string

    it('regulatory-packages.md does not contain "Add suppliers"', () => {
        expect(page).not.toContain('Add suppliers')
        expect(page).toContain('(Assign suppliers counts one per component)')
    })

    it('sbom-support-attestation.md: Attest N counts what the sweep writes, Apply to N what the selector matches', () => {
        const attestation = doc('sbom-support-attestation.md')
        const SENTENCE = '**Review selection** counts the components before you confirm. With **Shown components** the confirm button reads '
            + '**Attest N components**, where N is the number of components the sweep will write, without those it will skip or expects to fail, '
            + 'and it cannot be pressed when that number is 0. With **By ecosystem** or **By namespace** it reads **Apply to N components**, '
            + 'where N is the number of components the selector matches.'
        expect(attestation).toContain(SENTENCE)
        expect(attestation).not.toContain('**Review selection** counts what matches; the confirm button then reads')
    })

    it('FDAW-489 sweep: federated identities', () => {
        const access = readFileSync(resolve(__dirname, '../../../documentation_site/docs/configure/programmatic-access.md'), 'utf8')
        const sentences: [string, string][] = [
            [page, 'the second for a FREEFORM or USER API key or a federated identity (a CI job that a federated trust rule admits)'],
            [page, 'FREEFORM and USER API keys, and federated identities, read through the four programmatic operations below'],
            [page, 'FREEFORM and USER API keys, and federated identities, with read access read submissions'],
            [access, 'Supported for FREEFORM and USER keys, and federated identities, with read access'],
        ]
        for (const [text, s] of sentences) {
            expect(text, s).toContain(s)
            expect(lineWith(text, s), s).toMatch(ascii)
        }
        expect(page).not.toContain('the second for a FREEFORM or USER key.')
    })
})

// FDAW-399 4.2 (l): the timeline paragraph names the counted kinds of the "While drafting" line, says other changes are
// not counted with examples, points to the open draft's banner, and claims no list of uncounted changes is whole.
describe('documentation: the While drafting line (FDAW-399)', () => {
    const SENTENCES = 'Under each draft that became a version after this change, and under the open draft once the package has a '
        + 'version, one "While drafting" line counts these kinds of work saved while the draft was open: supplier sweeps, '
        + 'supplier, licence and description edits, support entries, hash justifications, hashes found in package registries, '
        + 'finding assessment changes, organization-wide assessments confirmed for the release, release content changes, edits '
        + 'of the cover summary, the displayed version, the device support dates, the organization FDA statements, the package '
        + 'settings and the SBOM profile, changes of the support disclosure and package registry lookup settings, and builds. '
        + "Other changes, such as a variant's outbound deliverables, new BOMs of deliverables or source code entries, settings "
        + 'that no longer apply, or scan results, are not counted here; while a draft is open, the banner on its card (above) '
        + 'lists the inputs that changed since its last build. The line names no one and is not part of the record of review, '
        + 'which lists the acts of its version and of the draft it was finalized from; what the work recorded is in the '
        + "version's documents."
    const paragraph = page.split('\n').find(l => l.startsWith('The **timeline** lists every act of the package')) as string

    it('the timeline paragraph holds the new sentences word for word, after its first sentence', () => {
        expect(paragraph).toBeDefined()
        expect(paragraph).toContain('so a draft that never became a version still leaves its trace. ' + SENTENCES
            + ' When the organization requires a second confirmer')
        expect(bannedWordsIn(SENTENCES)).toEqual([])
    })

    it('no round 3 wording is left, and the cover summary is among the counted kinds', () => {
        for (const x of ['Two changes keep no date', 'only two', 'cover summary is not counted', 'cover summary edits are not counted']) {
            expect(page).not.toContain(x)
        }
        expect(paragraph).toContain('edits of the cover summary')
    })

    it('the API list names draftActivityOfRelease after submissionsOfOrg', () => {
        expect(page).toContain('`submissionsOfOrg(org, kind, limit, offset)` (the organization list; only packages of components the '
            + 'caller can read, filtered before paging), `draftActivityOfRelease(release)`, ')
    })
})

// FDAW-369 T-12: the page says the methods statement names the components left out beside each count.
describe('FDAW-369: the SBOM methods statement names the components left out', () => {
    it('FDAW-369: the methods statement says it names the components left out', () => {
        const s = section(page, '### The SBOM methods statement')
        expect(s).toContain('the statement names the components left out, each once as name and version, at most 500 to a line'
            + ' and fewer when their names are long')
        expect(s).toContain('says "names not recorded"')
        expect(s).toContain('a line that has more ends "and more not listed"')
        expect(s).not.toContain('and the components left out are not listed')
    })
})

// FDAW-370 3.4: the page says the methods statement names the findings on the development tools left out, and makes no
// claim about the device.
describe('FDAW-370: the methods statement names the findings on development tools left out', () => {
    it('FDAW-370: the methods statement names each development tool left out with a finding', () => {
        const s = section(page, '### The SBOM methods statement')
        expect(s).toContain('names each one on which the release\'s vulnerability analysis reported a finding')
        expect(s).toContain('It does not say whether such a component is in the device')
        expect(s).not.toContain('not in the shipped device')
    })
})

// CBOM-29 (CBOM-6 4.4 test 3): the pages say that components of type cryptographic-asset are not judged by the
// component checks and not counted by the export's counts.
describe('CBOM-29: cryptographic assets in the scoring and export pages', () => {
    it('sbom-scoring.md says cryptographic-asset components are not judged', () => {
        const scoring = doc('sbom-scoring.md')
        const paragraph = scoring.split('\n\n').find(p => p.includes('`cryptographic-asset`')) as string
        expect(paragraph).toBeDefined()
        const text = paragraph.replace(/\n/g, ' ')
        expect(text).toContain('not judged by any component check')
        expect(text).toContain('FDA checker rule set 4')
    })

    it("exporting-compliance-artifacts.md's counts paragraph leaves cryptographic-asset nodes out", () => {
        const paragraph = exporting.split('\n\n').find(p => p.startsWith('With `derived-non-attested-current-state` the document also carries three counts')) as string
        expect(paragraph).toBeDefined()
        expect(paragraph.replace(/\n/g, ' ')).toContain('except nodes of type `cryptographic-asset`')
    })
})
