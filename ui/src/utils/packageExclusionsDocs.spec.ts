// What the documentation says about package exclusions: the points an administrator needs before the first upload, the same
// help as the editor has, and nothing that promises more than the list does.
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { EXCLUSIONS_HELP } from './packageExclusions'

const REPO = resolve(__dirname, '../../..')
const read = (path: string) => readFileSync(resolve(REPO, path), 'utf8')
const page = read('documentation_site/docs/integrations/dtrack.md')
const HEADING = '\n### Private packages\n'
const start = page.indexOf(HEADING)
const section = page.slice(start, page.indexOf('\n### ', start + HEADING.length))

describe('the section on private packages', () => {
    it('stands after what the internal Dependency-Track finds and before the first contact', () => {
        expect(page.split(HEADING)).toHaveLength(2)
        expect(start).toBeGreaterThan(page.indexOf('\n### What it finds, and what it misses\n'))
        expect(page.slice(start + section.length).startsWith('\n### What ReARM does on first contact\n')).toBe(true)
    })

    it.each([
        ['an existing installation', '- An existing installation: upgrade with the internal Dependency-Track turned off, enter the lists, then turn it on.'],
        ['a new installation', '- A new installation: enter the list before the first SBOM is uploaded.'],
        ['an organization that stops using an instance', '**When an organization stops using an instance,**'],
        ['the names left there', 'the exclusions are replaced or removed, and the packages left there are named to the registries and sent to Trivy'],
        ['the log of Dependency-Track', 'Dependency-Track writes the group and the name of each package whose mark changes into the log of its API server (level INFO).'],
        ['a shared instance', 'On a shared instance the list is not applied'],
        ['a check that is refused', 'A check can be refused for about a minute after the list was changed'],
        ['what is lost', 'Findings that only Trivy reports for it are no longer shown.']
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

it('is linked from where the reader meets it', () => {
    expect(read('documentation_site/docs/integrations/dtrackPackageRules.md').split('[package exclusions](/integrations/dtrack#private-packages)')).toHaveLength(3)
    expect(read('deploy/helm/rearm-helm/README.md')).toContain('The registries are asked about packages by name; see [Private packages]'
        + '(https://docs.rearmhq.com/integrations/dtrack.html#private-packages) in the documentation for how an organization keeps its own packages out.')
})
