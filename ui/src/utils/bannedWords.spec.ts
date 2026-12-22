// FDAW-214 T-18 (design 3.3): the banned-words check over the assessment, package and FDA copy of the UI, and over
// the FDA documentation pages. The rule and both lists are in ./bannedWords; the server's half is the Pro
// backend's test of the same lists. Copy a later task adds to a scanned module, template or page is checked here as soon
// as it merges; a new exemption is a person's decision (design 3.3.4; the fifth row is the operator's 214-EXEMPT),
// never a coder's own edit of this spec.
import { describe, expect, it, vi } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { parse as parseSfc } from '@vue/compiler-sfc'

vi.mock('./graphql', () => ({ default: { query: vi.fn(), mutate: vi.fn() } }))
vi.mock('./fetchClient', () => ({ fetchWithAuth: vi.fn() }))
vi.mock('sweetalert2', () => ({ default: { fire: vi.fn() } }))

import { BANNED_WORDS, BANNED_WORD_EXEMPTIONS, bannedWordsIn, exemptTextsAt } from './bannedWords'

const REPO = resolve(__dirname, '../../..')
const read = (path: string): string => readFileSync(resolve(REPO, path), 'utf8')

/** Every string reachable from `value`, by location: arrays and plain objects are walked, functions skipped. */
function moduleStrings (value: unknown, at: string, out: [string, string][] = []): [string, string][] {
    if (typeof value === 'string') {
        out.push([at, value])
    } else if (Array.isArray(value)) {
        value.forEach((v, i) => moduleStrings(v, at + '.' + i, out))
    } else if (value !== null && typeof value === 'object') {
        const proto = Object.getPrototypeOf(value)
        // A Vue ref or computed, a Map or a class instance is not plain copy: it is not walked into.
        if (proto === Object.prototype || proto === null) {
            for (const [k, v] of Object.entries(value as Record<string, unknown>)) moduleStrings(v, at + '.' + k, out)
        }
    }
    return out
}

/** Every exported string of a module namespace, at `<path> <export>[.<key>...]`. */
function exportedStrings (path: string, namespace: Record<string, unknown>): [string, string][] {
    const out: [string, string][] = []
    for (const [name, value] of Object.entries(namespace)) {
        for (const [at, text] of moduleStrings(value, name)) out.push([path + ' ' + at, text])
    }
    return out
}

// NodeTypes of @vue/compiler-core, which compiler-sfc does not re-export.
const ELEMENT = 1
const TEXT = 2
const ATTRIBUTE = 6

/** Every text node and static attribute value of a component's template, with where it sits. */
function templateTexts (source: string): [string, string][] {
    const ast: any = parseSfc(source).descriptor.template?.ast
    const out: [string, string][] = []
    const walk = (node: any) => {
        if (node.type === TEXT) {
            if (node.content.trim()) out.push(['text line ' + node.loc.start.line, node.content])
        } else if (node.type === ELEMENT) {
            for (const p of node.props ?? []) {
                if (p.type === ATTRIBUTE && p.value?.content) out.push([node.tag + ' ' + p.name + ' line ' + p.loc.start.line, p.value.content])
            }
        }
        for (const child of node.children ?? []) walk(child)
    }
    if (ast) walk(ast)
    return out
}

const MODULES: [string, () => Promise<Record<string, unknown>>][] = [
    ['ui/src/constants/vulnAnalysis.ts', () => import('@/constants/vulnAnalysis')],
    ['ui/src/constants/vulnAnalysisFieldHelp.ts', () => import('@/constants/vulnAnalysisFieldHelp')],
    ['ui/src/utils/assessmentFields.ts', () => import('./assessmentFields')],
    ['ui/src/utils/fdaLabels.ts', () => import('./fdaLabels')],
    ['ui/src/utils/packageSettings.ts', () => import('./packageSettings')],
    ['ui/src/utils/submissions.ts', () => import('./submissions')],
    ['ui/src/utils/submissionDrafts.ts', () => import('./submissionDrafts')],
    ['ui/src/utils/submissionActs.ts', () => import('./submissionActs')],
    ['ui/src/utils/medicalDeviceSetup.ts', () => import('./medicalDeviceSetup')],
    ['ui/src/utils/deviceSupportStatement.ts', () => import('./deviceSupportStatement')],
    ['ui/src/utils/fdaPremarketSwitch.ts', () => import('./fdaPremarketSwitch')],
    ['ui/src/utils/findingAnalysisLabels.ts', () => import('./findingAnalysisLabels')],
]

const COMPONENTS = ['CreateVulnAnalysisModal.vue', 'UpdateVulnAnalysisModal.vue', 'ViewVulnAnalysisModal.vue',
    'SubmissionDraftCard.vue', 'ReleaseSubmissionsPanel.vue', 'PackageSettingsEditor.vue', 'FdaPremarketSwitchSetting.vue',
    'SubmissionSecondConfirmerSetting.vue'].map(c => 'ui/src/components/' + c)

const DOCS = 'documentation_site/docs/workflows/'
const PAGES = ['fda-premarket-walkthrough.md', 'fda-validation-support.md', 'fda-residual-risk-and-update-plan.md',
    'fda-record-of-review.md'].map(p => DOCS + p)
const R1_AT = DOCS + 'regulatory-packages.md R-1'
const R1_START = 'Package versions and every submission act (on a draft or on a version) are insert-only in ReARM'

/** R-1's paragraph of regulatory-packages.md "Notifications and audit". */
function r1Paragraph (): string {
    const page = read(DOCS + 'regulatory-packages.md')
    const at = page.indexOf('\n' + R1_START)
    expect(at, 'R-1').toBeGreaterThan(-1)
    return page.slice(at + 1, page.indexOf('\n', at + 1))
}

/** Every scanned UI module string, by location id. */
async function allModuleStrings (): Promise<[string, string][]> {
    const out: [string, string][] = []
    for (const [path, load] of MODULES) out.push(...exportedStrings(path, await load()))
    out.push(...await legendStrings())
    return out
}

const LEGEND_AT = 'ui/src/utils/assessmentFields.ts assessmentRequiredLegend'

/**
 * FDAW-355: every legend line assessmentRequiredLegend builds, for each analysis state with known exploited and
 * regulatory each way. Its choice and known exploited sentences are template literals, not exported strings, so
 * the module walker does not reach them.
 */
async function legendStrings (): Promise<[string, string][]> {
    const { assessmentRequiredLegend } = await import('./assessmentFields')
    const { AnalysisState } = await import('@/constants/vulnAnalysis')
    const out: [string, string][] = []
    for (const state of Object.values(AnalysisState)) {
        for (const kev of [false, true]) {
            for (const regulatory of [false, true]) {
                const text = assessmentRequiredLegend(state, kev, regulatory)
                if (text) out.push([LEGEND_AT + '(' + state + ', ' + kev + ', ' + regulatory + ')', text])
            }
        }
    }
    return out
}

describe('bannedWordsIn (FDAW-214 T-18 a)', () => {
    it('finds each banned entry whatever its case, Known unacceptable over any white space', () => {
        expect(bannedWordsIn('it was signed')).toEqual(['signed'])
        expect(bannedWordsIn('Approved by QA')).toEqual(['approved'])
        expect(bannedWordsIn('AUTHORIZED user')).toEqual(['authorized'])
        expect(bannedWordsIn('a Critical finding')).toEqual(['critical'])
        expect(bannedWordsIn('known   unacceptable')).toEqual(['Known unacceptable'])
        expect(bannedWordsIn('known\nunacceptable')).toEqual(['Known unacceptable'])
        expect(bannedWordsIn('Reportable event')).toEqual(['reportable'])
    })

    it('finds Sign only as the whole, capitalised word', () => {
        expect(bannedWordsIn('Sign here')).toEqual(['Sign'])
        for (const pass of ['sign in', 'signing', 'Signature', 'Signal']) expect(bannedWordsIn(pass), pass).toEqual([])
    })

    it('finds nothing in a longer word', () => {
        for (const pass of ['unauthorized', 'unsigned', 'approval']) expect(bannedWordsIn(pass), pass).toEqual([])
    })

    it('answers in list order, and the decided help text is clean only with its exemption blanked', () => {
        const help = BANNED_WORD_EXEMPTIONS[0].text
        expect(bannedWordsIn(help)).toEqual(['critical', 'Known unacceptable'])
        expect(bannedWordsIn(help, [help])).toEqual([])
        expect(bannedWordsIn('Sign and approved, then signed', [])).toEqual(['signed', 'approved', 'Sign'])
    })
})

describe('the lists (FDAW-214 T-18 b)', () => {
    it('BANNED_WORDS is the list of design 3.3.1', () => {
        expect(BANNED_WORDS).toEqual(['signed', 'approved', 'authorized', 'Sign', 'critical', 'Known unacceptable', 'reportable'])
    })

    it('BANNED_WORD_EXEMPTIONS holds exactly the four rows of design 3.3.2 and the operator\'s fifth (214-EXEMPT)', () => {
        const help = 'FD&C Act 524B(b)(2): a regular cycle covers (A) known unacceptable vulnerabilities; out of cycle covers '
            + '(B) critical vulnerabilities that could cause uncontrolled risks.'
        expect(BANNED_WORD_EXEMPTIONS.map(e => [e.where, e.text])).toEqual([
            ['ui/src/constants/vulnAnalysisFieldHelp.ts FIELD_HELP.patchDisposition', help],
            ['documentation_site/docs/workflows/fda-residual-risk-and-update-plan.md', help],
            ['ui/src/utils/fdaLabels.ts ARTIFACT_TYPE_LABELS.SIGNED_PAYLOAD', 'Signed payload'],
            ['ui/src/utils/packageSettings.ts PACKAGE_ARTIFACT_TYPE_OPTIONS.21.label', 'Signed payload'],
            ['ui/src/utils/fdaLabels.ts HISTORY_SCOPE_LABELS.APPROVED_ENVIRONMENT', 'Approved environment'],
        ])
        for (const e of BANNED_WORD_EXEMPTIONS) expect(e.reason.length, e.where).toBeGreaterThan(0)
    })
})

describe('the scan (FDAW-214 T-18 c to f)', () => {
    it('(c) every exported string of the scanned modules holds no banned word after its location\'s exemptions', async () => {
        const strings = await allModuleStrings()
        expect(strings.length).toBeGreaterThan(100)
        const found = strings.map(([at, text]) => [at, bannedWordsIn(text, exemptTextsAt(at))] as const)
            .filter(([, words]) => words.length > 0)
        expect(found).toEqual([])
    })

    it('(d) every text node and static attribute of the scanned templates holds no banned word', () => {
        const found: [string, string, string[]][] = []
        for (const path of COMPONENTS) {
            const texts = templateTexts(read(path))
            expect(texts.length, path).toBeGreaterThan(0)
            for (const [at, text] of texts) {
                const words = bannedWordsIn(text, exemptTextsAt(path))
                if (words.length) found.push([path + ' ' + at, text, words])
            }
        }
        expect(found).toEqual([])
    })

    it('(e) Pages A, B, C and D and R-1\'s paragraph hold no banned word after their exemptions', () => {
        const found: [string, string[]][] = []
        for (const path of PAGES) {
            const words = bannedWordsIn(read(path), exemptTextsAt(path))
            if (words.length) found.push([path, words])
        }
        const r1 = bannedWordsIn(r1Paragraph(), exemptTextsAt(R1_AT))
        if (r1.length) found.push([R1_AT, r1])
        expect(found).toEqual([])
    })

    it('(f) every exemption\'s text occurs at its location, so no stale exemption stays', async () => {
        const at = new Map(await allModuleStrings())
        for (const path of PAGES) at.set(path, read(path))
        for (const e of BANNED_WORD_EXEMPTIONS) {
            const text = at.get(e.where)
            expect(text, e.where).toBeDefined()
            expect(text!.includes(e.text), e.where).toBe(true)
        }
    })
})

describe('the walkers are not vacuous (FDAW-214 T-18 g)', () => {
    it('the module walker reports a nested string at its location with its banned word', () => {
        const found = exportedStrings('made-up.ts', { A: 'x', B: { c: ['Approved here'] } })
            .map(([at, text]) => [at, bannedWordsIn(text)] as const).filter(([, w]) => w.length)
        expect(found).toEqual([['made-up.ts B.c.0', ['approved']]])
    })

    it('the template walker reports a static attribute holding Sign', () => {
        const texts = templateTexts('<template><n-button title="Sign">x</n-button></template>')
        expect(texts.map(([at, t]) => [at, t, bannedWordsIn(t)]).filter(([, , w]) => (w as string[]).length))
            .toEqual([['n-button title line 1', 'Sign', ['Sign']]])
    })

    it('the legend source reaches the choice and known exploited sentences (FDAW-355)', async () => {
        const texts = (await legendStrings()).map(([, t]) => t)
        expect(texts.length).toBe(20)
        for (const s of [' For Justification and Details, one of the two is enough.',
            ' For Responses, Recommendation and Workaround, one of the three is enough.',
            ' A known exploited finding needs Details in every state but In triage.']) {
            expect(texts.some(t => t.includes(s)), s).toBe(true)
        }
    })
})
