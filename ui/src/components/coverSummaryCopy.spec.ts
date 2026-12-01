import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * FDAW-188 (architecture round 2, section 4 test 1): the cover summary template is the
 * manufacturer's own summary of a release and its package, not the justification for missing
 * information (FDAW-154 split that out as the generated MISSING_INFORMATION part). The copy around
 * the field on Organization Settings and on the Release view's override must say so. Neither page
 * is mounted in tests, so both files are read as text, with comments removed (the
 * orgSettingsLicenseWiring.spec.ts regexes) and every run of white space collapsed to one space.
 */
function normalised (file: string): string {
    return readFileSync(fileURLToPath(new URL(file, import.meta.url)), 'utf8')
        .replace(/<!--[\s\S]*?-->/g, '')
        .replace(/\/\*[\s\S]*?\*\//g, '')
        .replace(/(^|[^:])\/\/.*$/gm, '$1')
        .replace(/\s+/g, ' ')
}

const org = normalised('./OrgSettings.vue')
const release = normalised('./ReleaseView.vue')

const ORG_LABEL = 'label="Cover summary template (submission)"'
const ORG_PLACEHOLDER = 'A short summary of the device software in this release and of what its package contains.'
const ORG_HELP = "The starting text for each release's cover summary: the manufacturer's own summary of the " +
    "release and its package, printed unchanged as the package's cover summary document. It has no fixed eSTAR " +
    'slot; use it in a cover letter or to introduce the cybersecurity documents. It is not the justification ' +
    'for missing information, which ReARM generates from the package SBOM. Finalize needs each release\'s own ' +
    'cover summary, different from this template.'

describe('FDAW-188 cover summary copy: Organization Settings', () => {
    it('1a: carries the new placeholder and help exactly', () => {
        expect(org).toContain(`placeholder="${ORG_PLACEHOLDER}"`)
        expect(org).toContain(ORG_HELP)
    })

    it.each([
        'justification for why per-component',
        'upstream end-of-support date is unavailable',
        'centre of the submission',
        'What the guidance asks for literally'
    ])('1b: no longer describes the missing-information justification (%s)', (old) => {
        expect(org).not.toContain(old)
    })

    it('1e: the help sits inside the n-form-item labelled Cover summary template (submission)', () => {
        const label = org.indexOf(ORG_LABEL)
        const help = org.indexOf(ORG_HELP)
        expect(label).toBeGreaterThanOrEqual(0)
        expect(help).toBeGreaterThan(label)
        const formItemStart = org.lastIndexOf('<n-form-item', label)
        expect(formItemStart).toBeGreaterThanOrEqual(0)
        expect(org.slice(label, help)).not.toContain('<n-form-item')
    })
})

describe('FDAW-188 cover summary copy: Release view override', () => {
    it.each([
        'Save cover summary',
        'Release cover summary updated.',
        'Release cover summary cleared; this release now inherits the organization default.',
        'does not remove the cover summary from the generated documents',
        'a package that requires a cover summary cannot be built'
    ])('1c: names the text a cover summary (%s)', (copy) => {
        expect(release).toContain(copy)
    })

    // The support attestation keeps its own, legitimate "justification" copy: only the five old
    // strings of the cover summary override are checked, never the word alone.
    it.each([
        'Save justification',
        'Release justification updated.',
        'Release justification cleared',
        'does not remove the justification from the generated documents',
        'generated documents carry no justification section'
    ])('1d: the old justification wording is gone (%s)', (old) => {
        expect(release).not.toContain(old)
    })
})
