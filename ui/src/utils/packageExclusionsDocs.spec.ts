// What the documentation says about package exclusions: the points an administrator needs before the first upload, the same
// help as the editor has, and nothing that promises more than the list does.
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { EXCLUSIONS_HELP } from './packageExclusions'
import { EFFECT_TEXT, KIND_OPTIONS, patternNotes } from './packagePatterns'

const REPO = resolve(__dirname, '../../..')
const read = (path: string) => readFileSync(resolve(REPO, path), 'utf8')
const page = read('documentation_site/docs/integrations/dtrack.md')
const HEADING = '\n### Private packages\n'
const PATTERNS_HEADING = '\n### Entries by package URL\n'
const sectionAt = (heading: string) => page.slice(page.indexOf(heading), page.indexOf('\n### ', page.indexOf(heading) + heading.length))
const start = page.indexOf(HEADING)
const section = sectionAt(HEADING)
const patterns = sectionAt(PATTERNS_HEADING)

describe('the section on private packages', () => {
    it('stands after what the internal Dependency-Track finds and before the entries by package URL', () => {
        expect(page.split(HEADING)).toHaveLength(2)
        expect(start).toBeGreaterThan(page.indexOf('\n### What it finds, and what it misses\n'))
        expect(page.slice(start + section.length).startsWith(PATTERNS_HEADING)).toBe(true)
    })

    it.each([
        ['an existing installation', '- An existing installation: upgrade with the internal Dependency-Track turned off, enter the lists, then turn it on.'],
        ['a new installation', '- A new installation: enter the list before the first SBOM is uploaded.'],
        ['an organization that stops using an instance', '**When an organization stops using an instance,**'],
        ['the names left there', 'the exclusions are replaced or removed, and the packages left there are named to the registries and sent to Trivy'],
        ['the log of Dependency-Track', 'Dependency-Track writes the group and the name of each package whose mark changes into the log of its API server (level INFO).'],
        ['a shared instance', 'On a shared instance the list is not applied'],
        ['a check that is refused', 'A check can be refused for about a minute after the list was changed'],
        ['what is lost', 'Findings that only Trivy reports for it are no longer shown.'],
        ['a list that stops being applied', 'All its names can then leave within minutes, also without a new upload.'],
        ['the proposals', 'A proposal means that your organization names the package as its own, and not that the package is private.']
    ])('says it of %s', (_name, text) => {
        expect(section).toContain(text)
    })

    it('has the help of the editor, row by row', () => {
        const rows = section.split('\n').filter(l => l.startsWith('| ')).slice(1)
        expect(rows).toEqual(EXCLUSIONS_HELP.map(h => `| ${h.packages[0].toUpperCase()}${h.packages.slice(1)} | ${h.entry} |`))
    })

    it('does not promise that nothing leaves, nor that no finding is lost', () => {
        for (const text of [section, read('deploy/helm/rearm-helm/README.md')]) {
            expect(text).not.toMatch(/(never|not|nothing|no \w+) leaves? (the|your|this) installation|stays? (in|inside|within) (the|your|this) installation/i)
            expect(text).not.toMatch(/(never|not) (takes?|removes?|hides?) (a|any) (vulnerability|finding)/i)
        }
    })
})

describe('the section on entries by package URL', () => {
    it('stands between the private packages and the first contact', () => {
        expect(page.split(PATTERNS_HEADING)).toHaveLength(2)
        expect(page.slice(page.indexOf(PATTERNS_HEADING) + patterns.length).startsWith('\n### What ReARM does on first contact\n')).toBe(true)
    })

    it('names the comparisons and the places as the window does', () => {
        const rows = patterns.split('\n').filter(l => l.startsWith('| ')).slice(1).map(l => l.split('|').map(c => c.trim()))
        const [contains, matches] = KIND_OPTIONS.map(k => k.label)
        expect(rows.map(c => [c[1], c[2]])).toEqual([[contains, EFFECT_TEXT.NO_ENRICHMENT_LOOKUP], [contains, EFFECT_TEXT.NO_REGISTRY_HASH_LOOKUP],
            [matches, EFFECT_TEXT.NO_LICENSE_VIOLATION]])
    })

    it('says of the two spellings of an npm scope what the window says', () => expect(patterns).toContain(patternNotes(true)[0]))

    it.each([
        ['what the other kind does not do', 'An entry by namespace or name acts on the internal Dependency-Track only. It does not stop enrichment or registry hash lookups.'],
        ['where the list acts', 'These entries never act on a Dependency-Track, and they act whether or not the organization uses an internal one.'],
        ['what an entry needs to match', 'A regular expression must match the whole package URL. It hides license violations only;'],
        ['what is built in', 'Packages whose package URL contains `pkg:generic/` are never sent to the enrichment service.'],
        ['an entry on a qualifier', 'ReARM stores them without most qualifiers, so an entry on a qualifier such as `repository_url` can act and still match none there.'],
        ['hashes found before', 'Hashes found earlier for a package that matches are left out of the SBOMs ReARM serves from then on.'],
        ['licenses filled in before', 'What was sent before stays sent, and licenses filled in before stay.'],
        ['a violation that is hidden', 'License violations: when ReARM next reads the results from Dependency-Track.'],
        ['a removed entry', 'the names of its packages can be sent outside the installation, which cannot be undone.']
    ])('says it of %s', (_name, text) => expect(patterns).toContain(text))
})

describe('the pages that described the patterns where they were edited before', () => {
    const DOCS = 'documentation_site/docs/'
    const PAGES = ['integrations/dtrack.md', 'integrations/dtrackPackageRules.md', 'integrations/dtrackMove.md', 'integrations/bear.md', 'workflows/regulatory-packages.md',
        'workflows/license-compliance.md', 'workflows/auditing-findings.md']
    const LINK = '(/integrations/dtrack#entries-by-package-url)'

    it.each(PAGES.filter(p => p !== 'integrations/dtrackMove.md' && p !== 'integrations/dtrack.md'))('%s points to the section', name => {
        expect(read(DOCS + name)).toContain(LINK)
    })

    it('BEAR: the first patterns go with the connection, and what happens to them afterwards', () => {
        const bear = read(DOCS + 'integrations/bear.md')
        for (const text of ['Enter them now: enrichment begins with the connection, also for SBOMs that are stored already.', 'enter both spellings, `@acme/` and `%40acme/`',
            'Changing the address or the key of the integration leaves them as they are. Deleting the integration removes them.']) expect(bear).toContain(text)
    })

    it('registry hashes: the entry comes before the switch, holds these lookups back only, and nobody is promised more', () => {
        const page = read(DOCS + 'workflows/regulatory-packages.md')
        for (const text of ['Before you turn it on, add an entry for every private package namespace', 'These lookups then leave its packages out.',
            'A package that already waits for its lookup when the entry is saved can still be asked for.', 'if the organization uses one, add an entry by namespace or name as well.']) expect(page).toContain(text)
        for (const name of PAGES) expect(read(DOCS + name), name).not.toMatch(/never sent to a public registry/)
    })

    it('none still sends the reader to the old fields', () => {
        for (const name of PAGES) {
            const text = read(DOCS + name)
            expect(text, name).not.toMatch(/Violation Ignore Regexes \S+ License|skip pattern \(one per line\)|have skip patterns of their own/)
            expect(text, name).not.toMatch(/missing in (the )?Community Edition/i)
        }
    })

    it('every link between these pages leads to a page and a heading that exist', () => {
        const slug = (h: string) => h.toLowerCase().replace(/`/g, '').replace(/[^\p{L}\p{N}]+/gu, '-').replace(/^-|-$/g, '').replace(/^(\d)/, '_$1')
        const anchors = (text: string) => [...text.matchAll(/^#+ (.+)$/gm)].map(m => slug(m[1]))
        let checked = 0
        for (const name of PAGES) {
            const text = read(DOCS + name)
            for (const [, path, anchor] of text.matchAll(/\]\((\/(?:integrations|workflows)\/[\w-]+)?(?:\.md)?#([\w-]+)\)/g)) {
                expect(anchors(path ? read(`${DOCS}${path.slice(1)}.md`) : text), `${name}: ${path ?? ''}#${anchor}`).toContain(anchor)
                checked++
            }
        }
        expect(checked).toBeGreaterThan(40)
    })
})

it('is linked from where the reader meets it', () => {
    expect(read('documentation_site/docs/integrations/dtrackPackageRules.md').split('[package exclusions](/integrations/dtrack#private-packages)')).toHaveLength(3)
    expect(read('deploy/helm/rearm-helm/README.md')).toContain('The registries are asked about packages by name; see [Private packages]'
        + '(https://docs.rearmhq.com/integrations/dtrack.html#private-packages) in the documentation for how an organization keeps its own packages out.')
})
