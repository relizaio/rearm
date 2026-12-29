// FDAW-214 T-21 (design 3.2, 3.4, 3.5): the FDA documentation pages say what the screens say, link each other, and
// make no claim of their own about which records are insert-only. Labels are read from the constants, never pinned as
// literals here, so a later task that changes a label changes the page with it.
import { describe, expect, it } from 'vitest'
import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'

import { PATCH_DISPOSITION_OPTIONS, RESIDUAL_RISK_OPTIONS, UPDATE_PLAN_LOCKED_NOTE } from '@/constants/vulnAnalysis'
import { FIELD_HELP } from '@/constants/vulnAnalysisFieldHelp'
import { BANNED_WORD_EXEMPTIONS } from './bannedWords'
import { PROSE_SLOT_LABELS } from './addendumDocument'

const DOCS = resolve(__dirname, '../../../documentation_site/docs')
const doc = (f: string): string => readFileSync(resolve(DOCS, 'workflows', f), 'utf8')
const pageA = doc('fda-premarket-walkthrough.md')
const pageB = doc('fda-validation-support.md')
const pageC = doc('fda-residual-risk-and-update-plan.md')
const pageD = doc('fda-record-of-review.md')
const links = (page: string, target: string): boolean => new RegExp('\\]\\(\\./' + target + '(\\.md)?[)#]').test(page)
const STATUTE_HELP = BANNED_WORD_EXEMPTIONS.find(e => e.where.endsWith('fda-residual-risk-and-update-plan.md'))!.text

describe('Page C: residual risk conclusion and update plan (FDAW-214 T-21)', () => {
    it('names every conclusion and update plan label as the dialogs show it', () => {
        for (const o of [...RESIDUAL_RISK_OPTIONS, ...PATCH_DISPOSITION_OPTIONS]) expect(pageC, o.value).toContain(o.label)
    })

    it('quotes the conclusion help, the decided update plan help text once, and the locked note', () => {
        expect(pageC).toContain(FIELD_HELP.residualRisk)
        expect(FIELD_HELP.patchDisposition).toContain(STATUTE_HELP)
        expect(pageC.split(STATUTE_HELP).length - 1).toBe(1)
        expect(pageC).toContain(UPDATE_PLAN_LOCKED_NOTE)
    })

    it('links Pages B and D', () => {
        expect(links(pageC, 'fda-validation-support')).toBe(true)
        expect(links(pageC, 'fda-record-of-review')).toBe(true)
    })

    it('holds the uncontrolled-risk line word for word after the awareness line (FDAW-227 architecture-8 3.7, O-4)', () => {
        const AWARENESS = '- When a finding is first recorded as exploitable, ReARM stores the date your organization became '
            + 'aware of it; see [Awareness date](./fda-awareness-date.md).'
        const UNCONTROLLED = '- While a finding is assessed as exploitable with the residual risk conclusion Not acceptable '
            + '(uncontrolled risk), ReARM shows the days since its awareness date, and the readiness row Uncontrolled risks '
            + 'in this release lists it; see [Awareness date and the 30/60-day flag](./fda-awareness-date.md).'
        const section = pageC.split('\n## Where the conclusion appears\n')[1].split('\n## ')[0].split('\n')
        expect(section.indexOf(AWARENESS)).toBeGreaterThan(-1)
        expect(section.indexOf(UNCONTROLLED)).toBe(section.indexOf(AWARENESS) + 1)
    })
})

describe('Page D: record of review, not a signature (FDAW-214 T-21)', () => {
    it('says what the record is not and names Part 11 and ISO 13485 4.1.6', () => {
        for (const s of ['not an electronic signature', 'Part 11', 'ISO 13485', '4.1.6']) expect(pageD, s).toContain(s)
    })

    it('states which records are insert-only only by link to Notifications and audit, with no trigger (design round 2)', () => {
        expect(pageD).toContain('\n## Which records are insert-only\n')
        expect(pageD).not.toContain('What the database refuses to change')
        expect(pageD).toMatch(/\]\(\.\/regulatory-packages(\.md)?#notifications-and-audit\)/)
        for (const claim of ['cannot be changed', 'immutable', 'trigger']) expect(pageD.toLowerCase(), claim).not.toContain(claim)
    })
})

describe('Page B: validating ReARM for FDA (FDAW-214 T-17, T-21)', () => {
    const INSERT_ONLY = "- **Which package records are insert-only.** Package versions and every submission act are insert-only in ReARM, "
        + "except the one-time fill of a version's reserved signature slot, which nothing writes today; audit rows of "
        + 'submissions are never updated. The database does not enforce this. The scope and its limits are stated in '
        + '[Notifications and audit](./regulatory-packages#notifications-and-audit).'

    it('holds the insert-only item word for word (design round 2)', () => {
        expect(pageB.split('\n')).toContain(INSERT_ONLY)
    })

    it('has no "cannot be changed", "immutable" or "trigger" of its own, and links Notifications and audit and Page D', () => {
        for (const claim of ['cannot be changed', 'immutable', 'trigger']) expect(pageB.toLowerCase(), claim).not.toContain(claim)
        expect(pageB).toMatch(/\]\(\.\/regulatory-packages(\.md)?#notifications-and-audit\)/)
        expect(links(pageB, 'fda-record-of-review')).toBe(true)
    })
})

describe('Page A and the sidebar (FDAW-214 T-21)', () => {
    it('FDAW-295: step 3 names the three labeling texts and where they are written', () => {
        const step3 = pageA.split('\n## 3. ')[1].split('\n## ')[0]
        for (const label of Object.values(PROSE_SLOT_LABELS)) expect(step3, label).toContain(label)
        expect(step3).toContain('Submission and labeling text')
    })

    it('FDAW-295: step 6 gives the Open link rule of the readiness rows, not "every row"', () => {
        const step6 = pageA.split('\n## 6. ')[1].split('\n## ')[0]
        expect(step6).toContain('**Open**')
        expect(step6).not.toContain('**Review** link')
        expect(step6).not.toContain('every row has')
        expect(step6).toContain('every other row')
        expect(step6).toContain('SBOM author and SBOM timestamp')
    })

    it('Page A links Pages B, C and D', () => {
        for (const p of ['fda-validation-support', 'fda-residual-risk-and-update-plan', 'fda-record-of-review']) {
            expect(links(pageA, p), p).toBe(true)
        }
    })

    // FDAW-550: #1142 (bd20d5f35) moved these pages into the 'ReARM Pro Only' group of Workflows and put the
    // awareness date page after the walkthrough; 'FDA checker rules' (a CLI page) stayed in the general list.
    it('the sidebar lists the four pages in order inside ReARM Pro Only, after Regulatory Packages and Submissions', () => {
        const config = readFileSync(resolve(DOCS, '.vitepress/config.mjs'), 'utf8')
        const lines = config.split('\n').map(l => l.trim())
        const group = lines.indexOf("{text: 'ReARM Pro Only', collapsed: false, items: [")
        expect(group).toBeGreaterThan(-1)
        const groupEnd = lines.indexOf(']}', group)
        expect(groupEnd).toBeGreaterThan(group)
        const at = lines.indexOf("{text: 'Regulatory Packages and Submissions', link: '/workflows/regulatory-packages'},", group)
        expect(at).toBeGreaterThan(group)
        const run = [
            "{text: 'FDA premarket, start to finish', link: '/workflows/fda-premarket-walkthrough'},",
            "{text: 'Awareness date and the 30/60-day flag', link: '/workflows/fda-awareness-date'},",
            "{text: 'Residual risk conclusion and update plan', link: '/workflows/fda-residual-risk-and-update-plan'},",
            "{text: 'Record of review, not a signature', link: '/workflows/fda-record-of-review'},",
            "{text: 'Validating ReARM for FDA', link: '/workflows/fda-validation-support'},",
        ]
        expect(lines.slice(at + 1, at + 1 + run.length)).toEqual(run)
        expect(at + run.length).toBeLessThan(groupEnd)
        for (const page of ['fda-premarket-walkthrough', 'fda-residual-risk-and-update-plan', 'fda-record-of-review',
            'fda-validation-support']) {
            expect(config.split("link: '/workflows/" + page + "'").length - 1, page).toBe(1)
            expect(existsSync(resolve(DOCS, 'workflows', page + '.md')), page).toBe(true)
        }
    })
})
