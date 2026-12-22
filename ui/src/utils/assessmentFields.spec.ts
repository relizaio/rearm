import { afterEach, beforeEach, describe, it, expect } from 'vitest'
import * as A from './assessmentFields'
import {
    DISCOVERY_METHOD_OPTIONS,
    MAX_CONTROLS,
    MAX_RESIDUAL_RISK_RATIONALE_LENGTH,
    MAX_RISK_FILE_REFERENCE_LENGTH,
    CONTROL_TYPE_PICKER_VALUES,
    PATCH_DISPOSITION_OPTIONS,
    RESIDUAL_RISK_OPTIONS,
    RISK_CONTROL_TYPE_OPTIONS,
    RISK_LEVEL_OPTIONS,
    UPDATE_PLAN_LOCKED_NOTE,
    UPDATE_PLAN_NOT_NEEDED_NOTE
} from '@/constants/vulnAnalysis'
import {
    applyUpdatePlanRule,
    assessmentFieldsAvailable,
    assessmentFormOf,
    assessmentInputOf,
    assessmentSummaryLines,
    canWriteFindingAnalysis,
    cleanControls,
    conclusionCarried,
    conclusionCarriedText,
    conclusionStampText,
    concluderText,
    controlTypeOptions,
    CONTROLS_NOT_IN_PLACE_NOTE,
    formatConcludedAt,
    LABELING_ONLY_NOTE,
    labelingOnly,
    type ConclusionRecord,
    effectivePatchDisposition,
    emptyAssessmentForm,
    hasConclusion,
    ASSESSMENT_GAP_LABELS,
    ASSESSMENT_IN_TRIAGE_NOTE,
    ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL,
    ASSESSMENT_KEV_NOTE,
    ASSESSMENT_MISSING_PREFIX,
    ASSESSMENT_MISSING_PREFIX_NEUTRAL,
    ASSESSMENT_PAIR_NOTE,
    ASSESSMENT_REQUIRED_LEGEND,
    ASSESSMENT_REQUIRED_LEGEND_NEUTRAL,
    ASSESSMENT_REQUIREMENTS,
    type AssessmentRequirementTable,
    ASSESSMENT_RESPONSE_NOTE,
    assessmentGapsOf,
    assessmentMissingText,
    assessmentRequiredLegend,
    assessmentSaveNotice,
    requiredAssessmentFields,
    type AnalysisAnswers,
    type AssessmentGapCode,
    shownAssessmentForm,
    updatePlanLocked,
    updatePlanOptions,
    validateControls,
    visibleAssessmentFields,
    type AssessmentForm
} from './assessmentFields'

/** FDAW-17c (FDAW-73 row 15): the triage editor's typed assessment fields, pure. */

const ORG = 'org-1'
const form = (over: Partial<AssessmentForm> = {}): AssessmentForm => ({ ...emptyAssessmentForm(), ...over })
const row = (type: string | null, description: string) => ({ type, description })

describe('option lists', () => {
    it('discovery methods: values and labels in enum order', () => {
        expect(DISCOVERY_METHOD_OPTIONS).toEqual([
            { label: 'SBOM analysis', value: 'SBOM_ANALYSIS' },
            { label: 'Security testing', value: 'SECURITY_TESTING' },
            { label: 'Supplier notification', value: 'SUPPLIER_NOTIFICATION' },
            { label: 'External report', value: 'EXTERNAL_REPORT' },
            { label: 'Internal review', value: 'INTERNAL_REVIEW' }
        ])
    })

    it('risk levels: values and labels in enum order', () => {
        expect(RISK_LEVEL_OPTIONS).toEqual([
            { label: 'High', value: 'HIGH' },
            { label: 'Medium', value: 'MEDIUM' },
            { label: 'Low', value: 'LOW' },
            { label: 'Negligible', value: 'NEGLIGIBLE' }
        ])
    })

    it('risk control types: values and labels in enum order', () => {
        expect(RISK_CONTROL_TYPE_OPTIONS).toEqual([
            { label: 'Design', value: 'DESIGN' },
            { label: 'Compensating', value: 'COMPENSATING' },
            { label: 'Labeling', value: 'LABELING' },
            { label: 'Planned update (not yet in place)', value: 'PLANNED_UPDATE' }
        ])
        expect(MAX_CONTROLS).toBe(10)
    })
})

describe('visibleAssessmentFields', () => {
    const none = { discoveryMethod: false, riskLevel: false, controls: false, residualRisk: false }

    it.each(['', 'IN_TRIAGE'])('%j shows none', (state) => {
        expect(visibleAssessmentFields(state)).toEqual(none)
    })

    it('null shows none', () => {
        expect(visibleAssessmentFields(null)).toEqual(none)
    })

    it('EXPLOITABLE shows all three and the residual risk conclusion (FDAW-162)', () => {
        expect(visibleAssessmentFields('EXPLOITABLE'))
            .toEqual({ discoveryMethod: true, riskLevel: true, controls: true, residualRisk: true })
    })

    it('RESOLVED shows all three, not the residual risk conclusion', () => {
        expect(visibleAssessmentFields('RESOLVED'))
            .toEqual({ discoveryMethod: true, riskLevel: true, controls: true, residualRisk: false })
    })

    it.each(['NOT_AFFECTED', 'FALSE_POSITIVE'])('%s shows the discovery method only', (state) => {
        expect(visibleAssessmentFields(state)).toEqual({ ...none, discoveryMethod: true })
    })
})

describe('FDAW-400: a typed field the state hides', () => {
    // the parity table of the backend's ShownAssessmentFieldsTest (4.1): state, discovery method, risk level and controls
    it.each([
        [null, false, false],
        ['IN_TRIAGE', false, false],
        ['EXPLOITABLE', true, true],
        ['NOT_AFFECTED', true, false],
        ['FALSE_POSITIVE', true, false],
        ['RESOLVED', true, true]
    ])('%s: discovery method %s, risk level and controls %s', (state, discovery, risk) => {
        const v = visibleAssessmentFields(state)
        expect([v.discoveryMethod, v.riskLevel, v.controls]).toEqual([discovery, risk, risk])
    })

    const w17 = {
        discoveryMethod: 'SBOM_ANALYSIS',
        riskLevel: 'MEDIUM',
        controls: [
            { type: 'PLANNED_UPDATE', description: 'Upgrade axios to 0.21.2' },
            { type: 'DESIGN', description: 'Input length is limited' }
        ],
        residualRiskAcceptability: 'ACCEPTABLE',
        patchDisposition: 'REGULAR_CYCLE',
        residualRiskRationale: 'Fixed in the next release.',
        riskFileReference: 'SRMR-014'
    }
    const risk = [
        'Risk level: Medium',
        'Risk control: Planned update (not yet in place): Upgrade axios to 0.21.2',
        'Risk control: Design: Input length is limited'
    ]
    const conclusion = [
        'Residual risk conclusion: Acceptable (controlled risk)',
        'Update plan: Regular update cycle',
        'Residual risk rationale: Fixed in the next release.',
        'Risk file reference: SRMR-014'
    ]

    it('NOT_AFFECTED lists the discovery method only', () => {
        expect(assessmentSummaryLines({ ...w17, state: 'NOT_AFFECTED' })).toEqual(['Discovery method: SBOM analysis'])
    })

    it('IN_TRIAGE lists none', () => {
        expect(assessmentSummaryLines({ ...w17, state: 'IN_TRIAGE' })).toEqual([])
    })

    it('RESOLVED lists the discovery method, the risk level and the controls, no residual risk line', () => {
        expect(assessmentSummaryLines({ ...w17, state: 'RESOLVED' }))
            .toEqual(['Discovery method: SBOM analysis', ...risk])
    })

    it('EXPLOITABLE with a conclusion lists every line, as before', () => {
        expect(assessmentSummaryLines({ ...w17, state: 'EXPLOITABLE' }))
            .toEqual(['Discovery method: SBOM analysis', ...risk, ...conclusion])
    })

    it('a NOT_AFFECTED entry keeps its withdrawal line first', () => {
        expect(assessmentSummaryLines({
            ...w17,
            state: 'NOT_AFFECTED',
            conclusionWithdrawal: { reason: 'wrong scope', withdrawnBy: 'u-1', withdrawnByName: 'Ana' }
        })).toEqual(['Residual risk conclusion withdrawn by Ana: wrong scope', 'Discovery method: SBOM analysis'])
    })
})

describe('assessmentInputOf', () => {
    const stored = form({
        discoveryMethod: 'SBOM_ANALYSIS',
        riskLevel: 'MEDIUM',
        controls: [row('DESIGN', 'isolated'), row('LABELING', 'warned')]
    })
    const copy = (f: AssessmentForm): AssessmentForm => ({ ...f, controls: f.controls.map(c => ({ ...c })) })

    it('nothing changed sends nothing', () => {
        expect(Object.keys(assessmentInputOf(stored, copy(stored)))).toHaveLength(0)
    })

    it('a risk level changed sends exactly that', () => {
        expect(assessmentInputOf(stored, { ...copy(stored), riskLevel: 'HIGH' })).toEqual({ riskLevel: 'HIGH' })
    })

    it('a discovery method changed sends exactly that', () => {
        expect(assessmentInputOf(stored, { ...copy(stored), discoveryMethod: 'SECURITY_TESTING' }))
            .toEqual({ discoveryMethod: 'SECURITY_TESTING' })
    })

    it('a cleared select sends nothing: null keeps the stored value on the server', () => {
        expect(assessmentInputOf(stored, { ...copy(stored), discoveryMethod: null, riskLevel: null })).toEqual({})
    })

    it('one control removed to none sends exactly an empty list', () => {
        const one = form({ controls: [row('DESIGN', 'isolated')] })
        expect(assessmentInputOf(one, form())).toEqual({ controls: [] })
    })

    it('the same controls in new array objects send no controls key', () => {
        const input = assessmentInputOf(stored, copy(stored))
        expect('controls' in input).toBe(false)
    })

    it('two controls swapped send the list in the new order', () => {
        const swapped = { ...copy(stored), controls: [row('LABELING', 'warned'), row('DESIGN', 'isolated')] }
        expect(assessmentInputOf(stored, swapped)).toEqual({
            controls: [{ type: 'LABELING', description: 'warned' }, { type: 'DESIGN', description: 'isolated' }]
        })
    })

    it('a row with a type and a blank description is kept for validation; a fully empty row is dropped', () => {
        const edited = form({ controls: [row('DESIGN', '   '), row(null, '  ')] })
        expect(assessmentInputOf(form(), edited)).toEqual({ controls: [{ type: 'DESIGN', description: '' }] })
    })

    it('descriptions are trimmed', () => {
        expect(assessmentInputOf(form(), form({ controls: [row('DESIGN', '  x ')] })))
            .toEqual({ controls: [{ type: 'DESIGN', description: 'x' }] })
    })

    it('a trimmed description equal to the stored one is no change', () => {
        expect(assessmentInputOf(stored, { ...copy(stored), controls: [row('DESIGN', ' isolated '), row('LABELING', 'warned')] }))
            .toEqual({})
    })

    it('a create with a discovery method only sends exactly that', () => {
        expect(assessmentInputOf(emptyAssessmentForm(), form({ discoveryMethod: 'SBOM_ANALYSIS' })))
            .toEqual({ discoveryMethod: 'SBOM_ANALYSIS' })
    })

    it('a create with nothing set sends nothing', () => {
        expect(assessmentInputOf(emptyAssessmentForm(), emptyAssessmentForm())).toEqual({})
    })
})

describe('shownAssessmentForm', () => {
    const initial = form({ discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'LOW', controls: [row('DESIGN', 'a')] })
    const edited = form({ discoveryMethod: 'EXTERNAL_REPORT', riskLevel: 'HIGH', controls: [] })

    it('a state that hides risk level and controls keeps their initial values, so they are not sent', () => {
        const shown = shownAssessmentForm(initial, edited, 'NOT_AFFECTED')
        expect(assessmentInputOf(initial, shown)).toEqual({ discoveryMethod: 'EXTERNAL_REPORT' })
    })

    it('in triage sends none of the three', () => {
        expect(assessmentInputOf(initial, shownAssessmentForm(initial, edited, 'IN_TRIAGE'))).toEqual({})
    })

    it('exploitable sends all three changes', () => {
        expect(assessmentInputOf(initial, shownAssessmentForm(initial, edited, 'EXPLOITABLE')))
            .toEqual({ discoveryMethod: 'EXTERNAL_REPORT', riskLevel: 'HIGH', controls: [] })
    })
})

describe('the gate mirror (FDAW-169 T-2)', () => {
    const A = (over: Partial<AnalysisAnswers> = {}): AnalysisAnswers =>
        ({ justification: null, details: '', responses: [], recommendation: '', workaround: '', ...over })
    const M = 'SBOM_ANALYSIS'
    const CTL = [row('COMPENSATING', 'Network segmentation')]
    const RATIONALE = 'Reachable only on the service port, which the device closes.'
    // FDAW-223: an Acceptable form carries an update plan, so the cases written before UPDATE_PLAN keep their gaps
    const complete = (over: Partial<AssessmentForm> = {}) => form({
        discoveryMethod: M, riskLevel: 'MEDIUM', controls: CTL, residualRiskAcceptability: 'ACCEPTABLE',
        residualRiskRationale: RATIONALE, patchDisposition: 'REGULAR_CYCLE', ...over
    })

    // The parity case table: the same cases, numbered the same, as the backend's AssessmentCompletenessTest
    // theParityCaseTableMatchesTheUiMirror. Change both.
    const cases: Array<[number, string | null, AnalysisAnswers, AssessmentForm, boolean, AssessmentGapCode[]]> = [
        [1, null, A(), form(), false, ['NO_ASSESSMENT']],
        [2, 'IN_TRIAGE', A(), form(), false, ['IN_TRIAGE']],
        [3, 'NOT_AFFECTED', A(), form(), false, ['DISCOVERY_METHOD', 'JUSTIFICATION_OR_EXPLANATION']],
        [4, 'NOT_AFFECTED', A({ justification: 'CODE_NOT_PRESENT' }), form({ discoveryMethod: M }), false, []],
        [5, 'FALSE_POSITIVE', A({ details: '  ' }), form({ discoveryMethod: M }), false, ['JUSTIFICATION_OR_EXPLANATION']],
        [6, 'RESOLVED', A(), form({ discoveryMethod: M }), false, ['EXPLANATION']],
        [7, 'RESOLVED', A({ details: 'Fixed in 5.4.9' }), form({ discoveryMethod: M }), false, []],
        [8, 'EXPLOITABLE', A(), form(), false, ['DISCOVERY_METHOD', 'RISK_LEVEL', 'CONTROLS', 'RESPONSE',
            'RESIDUAL_RISK_ACCEPTABILITY', 'RESIDUAL_RISK_RATIONALE']],
        [9, 'EXPLOITABLE', A({ workaround: 'Disable the port' }), complete(), false, []],
        [10, 'EXPLOITABLE', A({ responses: ['UPDATE'] }), complete({ residualRiskRationale: '  ' }), false,
            ['RESIDUAL_RISK_RATIONALE']],
        [11, 'NOT_AFFECTED', A({ justification: 'CODE_NOT_PRESENT' }), form({ discoveryMethod: M }), true, ['EXPLANATION']],
        [12, 'RESOLVED', A(), form({ discoveryMethod: M }), true, ['EXPLANATION']],
        [13, 'IN_TRIAGE', A(), form(), true, ['IN_TRIAGE']],
        [14, 'EXPLOITABLE', A({ responses: ['UPDATE'], details: 'Reachable via port' }), complete(), true, []]
    ]

    it.each(cases)('case %i', (_n, state, answers, f, kev, gaps) => {
        expect(assessmentGapsOf(state, answers, f, kev)).toEqual(gaps)
    })

    it('the labels are the backend AssessmentLabels, word for word', () => {
        expect(ASSESSMENT_GAP_LABELS).toEqual({
            NO_PACKAGE_IDENTIFIER: 'package identifier',
            NO_ASSESSMENT: 'no assessment',
            IN_TRIAGE: 'in triage',
            DISCOVERY_METHOD: 'discovery method',
            JUSTIFICATION_OR_EXPLANATION: 'justification or explanation',
            EXPLANATION: 'explanation',
            RISK_LEVEL: 'risk level',
            CONTROLS: 'controls',
            CONTROLS_NOT_IN_PLACE: 'control in place (a planned update is not one)',
            RESPONSE: 'response',
            RESIDUAL_RISK_ACCEPTABILITY: 'residual risk conclusion',
            RESIDUAL_RISK_RATIONALE: 'residual risk rationale',
            UPDATE_PLAN: 'update plan',
            CONCLUSION_NOT_RECONFIRMED: 'residual risk conclusion confirmed since the finding became exploitable again'
        })
    })

    it('a form value under a hidden state does not count once the shown form is taken', () => {
        const typed = complete()
        const shown = shownAssessmentForm(emptyAssessmentForm(), typed, 'NOT_AFFECTED')
        expect(assessmentGapsOf('NOT_AFFECTED', A({ justification: 'CODE_NOT_PRESENT' }), shown, false)).toEqual([])
        expect(assessmentGapsOf('EXPLOITABLE', A({ responses: ['UPDATE'] }),
            shownAssessmentForm(emptyAssessmentForm(), form({ discoveryMethod: M, riskLevel: 'LOW' }), 'NOT_AFFECTED'), false))
            .toEqual(['RISK_LEVEL', 'CONTROLS', 'RESIDUAL_RISK_ACCEPTABILITY', 'RESIDUAL_RISK_RATIONALE'])
        // EXPLOITABLE values, then NOT_AFFECTED: no RISK_LEVEL
        expect(assessmentGapsOf('NOT_AFFECTED', A(), shownAssessmentForm(emptyAssessmentForm(),
            form({ riskLevel: 'HIGH' }), 'NOT_AFFECTED'), false)).not.toContain('RISK_LEVEL')
    })

    it('controls with only an empty row count as none', () => {
        expect(assessmentGapsOf('EXPLOITABLE', A({ responses: ['UPDATE'] }), complete({ controls: [row(null, '  ')] }), false))
            .toEqual(['CONTROLS'])
    })

    const none = { discoveryMethod: false, riskLevel: false, controls: false, responses: false, recommendation: false,
        workaround: false, justification: false, details: false, residualRiskAcceptability: false,
        residualRiskRationale: false, patchDisposition: false }
    const exploitable = { ...none, discoveryMethod: true, riskLevel: true, controls: true, responses: true,
        recommendation: true, workaround: true, residualRiskAcceptability: true, residualRiskRationale: true }
    const BASE = ASSESSMENT_REQUIRED_LEGEND
    const marks: Array<[string | null, boolean, object, string | null]> = [
        [null, false, none, null],
        [null, true, none, null],
        ['IN_TRIAGE', false, none, ASSESSMENT_IN_TRIAGE_NOTE],
        ['IN_TRIAGE', true, none, ASSESSMENT_IN_TRIAGE_NOTE],
        ['NOT_AFFECTED', false, { ...none, discoveryMethod: true, justification: true, details: true }, BASE + ASSESSMENT_PAIR_NOTE],
        ['NOT_AFFECTED', true, { ...none, discoveryMethod: true, details: true }, BASE + ASSESSMENT_KEV_NOTE],
        ['FALSE_POSITIVE', false, { ...none, discoveryMethod: true, justification: true, details: true }, BASE + ASSESSMENT_PAIR_NOTE],
        ['FALSE_POSITIVE', true, { ...none, discoveryMethod: true, details: true }, BASE + ASSESSMENT_KEV_NOTE],
        ['RESOLVED', false, { ...none, discoveryMethod: true, details: true }, BASE],
        ['RESOLVED', true, { ...none, discoveryMethod: true, details: true }, BASE + ASSESSMENT_KEV_NOTE],
        ['EXPLOITABLE', false, exploitable, BASE + ASSESSMENT_RESPONSE_NOTE],
        ['EXPLOITABLE', true, { ...exploitable, details: true }, BASE + ASSESSMENT_RESPONSE_NOTE + ASSESSMENT_KEV_NOTE]
    ]

    it.each(marks)('marks and legend for %s (kev %s)', (state, kev, expected, legend) => {
        expect(requiredAssessmentFields(state, kev)).toEqual(expected)
        expect(assessmentRequiredLegend(state, kev, true)).toBe(legend)
    })

    // FDAW-231 T-5: the same cases, neutral while FDA premarket is not offered
    it.each(marks)('neutral legend for %s (kev %s)', (state, kev, _expected, legend) => {
        const neutral = legend === null ? null
            : legend === ASSESSMENT_IN_TRIAGE_NOTE ? ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL
                : ASSESSMENT_REQUIRED_LEGEND_NEUTRAL + legend.slice(BASE.length)
        expect(assessmentRequiredLegend(state, kev, false)).toBe(neutral)
        if (neutral && neutral !== ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL) {
            expect(neutral.startsWith(ASSESSMENT_REQUIRED_LEGEND_NEUTRAL)).toBe(true)
        }
    })

    it('the choice and KEV sentences the table builds are the FDAW-169 constants', () => {
        expect(assessmentRequiredLegend('NOT_AFFECTED', false, true)).toBe(BASE + ASSESSMENT_PAIR_NOTE)
        expect(assessmentRequiredLegend('EXPLOITABLE', false, true)).toBe(BASE + ASSESSMENT_RESPONSE_NOTE)
        expect(assessmentRequiredLegend('RESOLVED', true, true)).toBe(BASE + ASSESSMENT_KEV_NOTE)
    })

    it('the legend texts', () => {
        expect(ASSESSMENT_REQUIRED_LEGEND).toBe('Fields marked * are needed before a regulatory package can be confirmed or finalized.'
            + ' Save is not blocked.')
        expect(ASSESSMENT_PAIR_NOTE).toBe(' For Justification and Details, one of the two is enough.')
        expect(ASSESSMENT_RESPONSE_NOTE).toBe(' For Responses, Recommendation and Workaround, one of the three is enough.')
        expect(ASSESSMENT_KEV_NOTE).toBe(' A known exploited finding needs Details in every state but In triage.')
        expect(ASSESSMENT_IN_TRIAGE_NOTE).toBe('A finding in triage is not assessed for a regulatory package.')
        expect(ASSESSMENT_REQUIRED_LEGEND_NEUTRAL).toBe('Fields marked * complete the assessment. Save is not blocked.')
        expect(ASSESSMENT_MISSING_PREFIX_NEUTRAL).toBe('Still missing for a complete assessment: ')
        expect(ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL).toBe('A finding in triage is not yet assessed.')
    })

    it('no wording text holds a banned word (FDAW-214 list)', () => {
        const texts = [ASSESSMENT_REQUIRED_LEGEND, ASSESSMENT_REQUIRED_LEGEND_NEUTRAL, ASSESSMENT_MISSING_PREFIX,
            ASSESSMENT_MISSING_PREFIX_NEUTRAL, ASSESSMENT_IN_TRIAGE_NOTE, ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL]
        for (const t of texts) {
            for (const w of ['signed', 'approved', 'authorized', 'Sign', 'critical', 'Known unacceptable', 'reportable']) {
                expect(t.includes(w), `${w} in ${t}`).toBe(false)
            }
        }
    })

    it('the missing text and the save notice', () => {
        const prefix = 'Needed before a regulatory package can be confirmed or finalized: '
        const neutral = 'Still missing for a complete assessment: '
        for (const regulatory of [true, false]) {
            expect(assessmentMissingText([], regulatory)).toBeNull()
            expect(assessmentMissingText(['IN_TRIAGE'], regulatory)).toBeNull()
            expect(assessmentSaveNotice([], regulatory)).toBeNull()
        }
        expect(assessmentMissingText(['DISCOVERY_METHOD', 'RISK_LEVEL'], true)).toBe(prefix + 'discovery method, risk level')
        expect(assessmentMissingText(['NO_ASSESSMENT'], true)).toBe(prefix + 'no assessment')
        expect(assessmentMissingText(['DISCOVERY_METHOD'], true)).toBe(prefix + 'discovery method')
        expect(assessmentMissingText(['DISCOVERY_METHOD'], false)).toBe(neutral + 'discovery method')
        expect(assessmentSaveNotice(['IN_TRIAGE'], true)).toBe(ASSESSMENT_IN_TRIAGE_NOTE)
        expect(assessmentSaveNotice(['IN_TRIAGE'], false)).toBe(ASSESSMENT_IN_TRIAGE_NOTE_NEUTRAL)
        expect(assessmentSaveNotice(['DISCOVERY_METHOD'], true)).toBe(prefix + 'discovery method')
        expect(assessmentSaveNotice(['DISCOVERY_METHOD'], false)).toBe(neutral + 'discovery method')
    })
})

describe('table-driven requirements (FDAW-231 T-7)', () => {
    const A = (over: Partial<AnalysisAnswers> = {}): AnalysisAnswers =>
        ({ justification: null, details: '', responses: [], recommendation: '', workaround: '', ...over })
    const withRows = (...rows: AssessmentRequirementTable['requirements']): AssessmentRequirementTable =>
        ({ ...ASSESSMENT_REQUIREMENTS, requirements: [...ASSESSMENT_REQUIREMENTS.requirements, ...rows] })
    const plan = withRows({ gap: 'RISK_LEVEL', states: ['EXPLOITABLE'], kevOnly: false, conclusion: null,
        anyOf: ['PATCH_DISPOSITION'] })
    const complete = (over: Partial<AssessmentForm> = {}) => form({
        discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'MEDIUM', controls: [row('COMPENSATING', 'Network segmentation')],
        residualRiskAcceptability: 'ACCEPTABLE', residualRiskRationale: 'Reachable only on the service port.', ...over
    })

    it('a one-field row marks its field', () => {
        expect(requiredAssessmentFields('EXPLOITABLE', false, plan).patchDisposition).toBe(true)
        expect(requiredAssessmentFields('EXPLOITABLE', false).patchDisposition).toBe(false)
        expect(requiredAssessmentFields('RESOLVED', false, plan).patchDisposition).toBe(false)
    })

    it('a new gap is listed until its field is answered', () => {
        const answers = A({ responses: ['UPDATE'] })
        // FDAW-223: the real UPDATE_PLAN row lists its gap on the Acceptable form without a plan
        expect(assessmentGapsOf('EXPLOITABLE', answers, complete(), false)).toEqual(['UPDATE_PLAN'])
        expect(assessmentGapsOf('EXPLOITABLE', answers, complete({ patchDisposition: null }), false, plan))
            .toEqual(['RISK_LEVEL', 'UPDATE_PLAN'])
        expect(assessmentGapsOf('EXPLOITABLE', answers, complete({ patchDisposition: 'REGULAR_CYCLE' }), false, plan))
            .toEqual([])
    })

    it('a three-field row adds its choice sentence', () => {
        const table = withRows({ gap: 'CONTROLS', states: ['RESOLVED'], kevOnly: false, conclusion: null,
            anyOf: ['RISK_LEVEL', 'CONTROLS', 'PATCH_DISPOSITION'] })
        expect(assessmentRequiredLegend('RESOLVED', false, true, table)).toBe(ASSESSMENT_REQUIRED_LEGEND
            + ' For Risk level, Risk controls and Update plan, one of the three is enough.')
        const marks = requiredAssessmentFields('RESOLVED', false, table)
        expect([marks.riskLevel, marks.controls, marks.patchDisposition]).toEqual([true, true, true])
    })

    it('a row with more than three fields says one of them', () => {
        const table = withRows({ gap: 'CONTROLS', states: ['RESOLVED'], kevOnly: false, conclusion: null,
            anyOf: ['RISK_LEVEL', 'CONTROLS', 'RESPONSES', 'WORKAROUND'] })
        expect(assessmentRequiredLegend('RESOLVED', false, false, table)).toBe(ASSESSMENT_REQUIRED_LEGEND_NEUTRAL
            + ' For Risk level, Risk controls, Responses and Workaround, one of them is enough.')
    })

    it('an unknown field id keeps its gap listed and marks nothing', () => {
        const table = withRows({ gap: 'RISK_LEVEL', states: ['RESOLVED'], kevOnly: false, conclusion: null,
            anyOf: ['NOT_A_FIELD'] })
        expect(assessmentGapsOf('RESOLVED', A({ details: 'Fixed' }), form({ discoveryMethod: 'SBOM_ANALYSIS' }), false,
            table)).toEqual(['RISK_LEVEL'])
        expect(requiredAssessmentFields('RESOLVED', false, table)).toEqual(requiredAssessmentFields('RESOLVED', false))
        expect(assessmentRequiredLegend('RESOLVED', false, true, table)).toBe(ASSESSMENT_REQUIRED_LEGEND)
    })
})

describe('a control in place and an update plan with an Acceptable conclusion (FDAW-223 T-11)', () => {
    const A = (over: Partial<AnalysisAnswers> = {}): AnalysisAnswers =>
        ({ justification: null, details: 'x', responses: ['UPDATE'], recommendation: '', workaround: '', ...over })
    const ex = (conclusion: string | null, plan: string | null, ...types: string[]) => form({
        discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'MEDIUM', controls: types.map(t => row(t, 'Control')),
        residualRiskAcceptability: conclusion, residualRiskRationale: 'Reachable only on the service port.',
        patchDisposition: plan
    })
    const P = 'PLANNED_UPDATE'
    // the same cases, lettered the same, as the backend's AssessmentCompletenessTest
    // anAcceptableConclusionNeedsAControlInPlaceAndAnUpdatePlan
    const cases: Array<[string, AssessmentForm, AssessmentGapCode[]]> = [
        ['(a)', ex('ACCEPTABLE', 'REGULAR_CYCLE', P), ['CONTROLS_NOT_IN_PLACE']],
        ['(b)', ex('ACCEPTABLE', 'REGULAR_CYCLE', P, P), ['CONTROLS_NOT_IN_PLACE']],
        ['(c)', ex('ACCEPTABLE', 'REGULAR_CYCLE', P, 'DESIGN'), []],
        ['(d)', ex('ACCEPTABLE', 'REGULAR_CYCLE', 'LABELING'), []],
        ['(e)', ex('ACCEPTABLE', 'REGULAR_CYCLE'), ['CONTROLS']],
        // (f) the dialog holds the effective plan: Not acceptable reads Out-of-cycle
        ['(f)', ex('NOT_ACCEPTABLE', 'OUT_OF_CYCLE', P), []],
        ['(f) no plan held', ex('NOT_ACCEPTABLE', null, P), []],
        ['(g)', ex('ACCEPTABLE', null, 'COMPENSATING'), ['UPDATE_PLAN']],
        ['(g) not needed', ex('ACCEPTABLE', 'NOT_NEEDED', 'COMPENSATING'), []],
        ['(g) out of cycle', ex('ACCEPTABLE', 'OUT_OF_CYCLE', 'COMPENSATING'), []],
        ['(h)', ex(null, null, P), ['RESIDUAL_RISK_ACCEPTABILITY']],
        ['(i)', ex('ACCEPTABLE', null, P), ['CONTROLS_NOT_IN_PLACE', 'UPDATE_PLAN']]
    ]

    it.each(cases)('case %s', (_n, f, gaps) => {
        expect(assessmentGapsOf('EXPLOITABLE', A(), f, false)).toEqual(gaps)
    })

    it('(j) a not affected form with an Acceptable conclusion and no plan has no new gap', () => {
        expect(assessmentGapsOf('NOT_AFFECTED', A({ justification: 'CODE_NOT_PRESENT' }), ex('ACCEPTABLE', null, P), false))
            .toEqual([])
    })

    it('Update plan is marked only when Acceptable is chosen', () => {
        expect(requiredAssessmentFields('EXPLOITABLE', false, ASSESSMENT_REQUIREMENTS, 'ACCEPTABLE').patchDisposition)
            .toBe(true)
        expect(requiredAssessmentFields('EXPLOITABLE', false, ASSESSMENT_REQUIREMENTS, null).patchDisposition).toBe(false)
        expect(requiredAssessmentFields('EXPLOITABLE', false, ASSESSMENT_REQUIREMENTS, 'NOT_ACCEPTABLE').patchDisposition)
            .toBe(false)
        expect(requiredAssessmentFields('EXPLOITABLE', true, ASSESSMENT_REQUIREMENTS, 'ACCEPTABLE').patchDisposition)
            .toBe(true)
        expect(requiredAssessmentFields('RESOLVED', false, ASSESSMENT_REQUIREMENTS, 'ACCEPTABLE').patchDisposition)
            .toBe(false)
        // the legend takes no conclusion and is unchanged: the conclusion rows are one-field rows
        expect(assessmentRequiredLegend('EXPLOITABLE', false, true)).toBe(ASSESSMENT_REQUIRED_LEGEND
            + ASSESSMENT_RESPONSE_NOTE)
    })

    it('labelingOnly: labeling is the only control in place under Acceptable', () => {
        expect(labelingOnly('EXPLOITABLE', ex('ACCEPTABLE', 'REGULAR_CYCLE', 'LABELING'))).toBe(true)
        expect(labelingOnly('EXPLOITABLE', ex('ACCEPTABLE', 'REGULAR_CYCLE', 'LABELING', P))).toBe(true)
        expect(labelingOnly('EXPLOITABLE', ex('ACCEPTABLE', 'REGULAR_CYCLE', 'LABELING', 'DESIGN'))).toBe(false)
        expect(labelingOnly('EXPLOITABLE', ex('NOT_ACCEPTABLE', 'OUT_OF_CYCLE', 'LABELING'))).toBe(false)
        expect(labelingOnly('EXPLOITABLE', ex(null, null, 'LABELING'))).toBe(false)
        expect(labelingOnly('EXPLOITABLE', ex('ACCEPTABLE', 'REGULAR_CYCLE'))).toBe(false)
        expect(labelingOnly('EXPLOITABLE', ex('ACCEPTABLE', 'REGULAR_CYCLE', P))).toBe(false)
        expect(labelingOnly('RESOLVED', ex('ACCEPTABLE', 'REGULAR_CYCLE', 'LABELING'))).toBe(false)
    })

    it('the two notes, word for word, with none of the banned words', () => {
        expect(CONTROLS_NOT_IN_PLACE_NOTE).toBe('A planned update does not control the risk until it ships. Add a design,'
            + ' compensating or labeling control, or conclude Not acceptable (uncontrolled risk).')
        expect(LABELING_ONLY_NOTE).toBe('Labeling is the only risk control in place. Check that your risk management'
            + ' file supports Acceptable (controlled risk) with labeling alone.')
        for (const t of [CONTROLS_NOT_IN_PLACE_NOTE, LABELING_ONLY_NOTE]) {
            for (const w of ['signed', 'approved', 'authorized', 'Sign', 'critical', 'Known unacceptable', 'reportable']) {
                expect(t.includes(w), `${w} in ${t}`).toBe(false)
            }
        }
    })
})

describe('the residual risk conclusion (FDAW-162 T-12)', () => {
    const stored = form({
        residualRiskAcceptability: 'ACCEPTABLE',
        residualRiskRationale: 'Port closed in the field.',
        riskFileReference: 'SRMR-014 section 4.2'
    })
    const MISSING = 'Needed before a regulatory package can be confirmed or finalized: '

    it('the residual risk options: values and labels', () => {
        expect(RESIDUAL_RISK_OPTIONS).toEqual([
            { label: 'Acceptable (controlled risk)', value: 'ACCEPTABLE' },
            { label: 'Not acceptable (uncontrolled risk)', value: 'NOT_ACCEPTABLE' }
        ])
        expect(MAX_RESIDUAL_RISK_RATIONALE_LENGTH).toBe(2048)
        expect(MAX_RISK_FILE_REFERENCE_LENGTH).toBe(512)
    })

    it('the acceptability is sent only when changed', () => {
        expect(assessmentInputOf(stored, { ...stored })).toEqual({})
        expect(assessmentInputOf(stored, { ...stored, residualRiskAcceptability: 'NOT_ACCEPTABLE' }))
            .toEqual({ residualRiskAcceptability: 'NOT_ACCEPTABLE' })
        expect(assessmentInputOf(stored, { ...stored, residualRiskAcceptability: null })).toEqual({})
    })

    it('a changed rationale or reference is sent trimmed; whitespace around the stored text is no change', () => {
        expect(assessmentInputOf(stored, { ...stored, residualRiskRationale: '  Fixed in 2.5.  ' }))
            .toEqual({ residualRiskRationale: 'Fixed in 2.5.' })
        expect(assessmentInputOf(stored, { ...stored, riskFileReference: ' SRMR-015 ' }))
            .toEqual({ riskFileReference: 'SRMR-015' })
        expect(assessmentInputOf(stored, { ...stored, riskFileReference: ' SRMR-014 section 4.2 ' })).toEqual({})
    })

    it('an erased stored text is sent as an empty string, which clears it', () => {
        expect(assessmentInputOf(stored, { ...stored, residualRiskRationale: '   ', riskFileReference: '' }))
            .toEqual({ residualRiskRationale: '', riskFileReference: '' })
    })

    it('a create sends what was typed and nothing for the empty texts', () => {
        expect(assessmentInputOf(emptyAssessmentForm(), form({ residualRiskAcceptability: 'ACCEPTABLE',
            residualRiskRationale: 'why' }))).toEqual({ residualRiskAcceptability: 'ACCEPTABLE', residualRiskRationale: 'why' })
    })

    it('a NOT_AFFECTED state keeps the three initial values, so nothing is sent', () => {
        const edited = form({ residualRiskAcceptability: 'NOT_ACCEPTABLE', residualRiskRationale: '', riskFileReference: 'x' })
        const shown = shownAssessmentForm(stored, edited, 'NOT_AFFECTED')
        expect(shown.residualRiskAcceptability).toBe('ACCEPTABLE')
        expect(shown.residualRiskRationale).toBe('Port closed in the field.')
        expect(shown.riskFileReference).toBe('SRMR-014 section 4.2')
        expect(assessmentInputOf(stored, shown)).toEqual({})
        expect(assessmentInputOf(stored, shownAssessmentForm(stored, edited, 'EXPLOITABLE')))
            .toEqual({ residualRiskAcceptability: 'NOT_ACCEPTABLE', residualRiskRationale: '', riskFileReference: 'x' })
    })

    it('the missing text names the residual risk pair the gate would call missing (moved to assessmentGapsOf by FDAW-169)', () => {
        // an exploitable form with everything but the residual risk pair
        const answers = { justification: null, details: '', responses: ['UPDATE'], recommendation: '', workaround: '' }
        // FDAW-223: with the update plan an Acceptable conclusion needs
        const rest = { discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'LOW', controls: [row('DESIGN', 'Segmentation')],
            patchDisposition: 'REGULAR_CYCLE' }
        const missing = (f: AssessmentForm) => assessmentMissingText(assessmentGapsOf('EXPLOITABLE', answers, f, false), true)
        expect(assessmentMissingText(assessmentGapsOf('NOT_AFFECTED', { ...answers, justification: 'CODE_NOT_PRESENT' },
            form({ discoveryMethod: 'SBOM_ANALYSIS' }), false), true)).toBeNull()
        expect(missing({ ...stored, ...rest })).toBeNull()
        expect(missing(form(rest))).toBe(
            'Needed before a regulatory package can be confirmed or finalized: residual risk conclusion, residual risk rationale')
        expect(missing({ ...stored, ...rest, residualRiskAcceptability: null })).toBe(MISSING + 'residual risk conclusion')
        expect(missing({ ...stored, ...rest, residualRiskRationale: '  ' })).toBe(MISSING + 'residual risk rationale')
        expect(ASSESSMENT_MISSING_PREFIX).toBe(MISSING)
    })

    it('a record fills the three; a history entry names them by their labels', () => {
        expect(assessmentFormOf({ residualRiskAcceptability: 'NOT_ACCEPTABLE', residualRiskRationale: 'r', riskFileReference: 'f' }))
            .toEqual(form({ residualRiskAcceptability: 'NOT_ACCEPTABLE', residualRiskRationale: 'r', riskFileReference: 'f',
                patchDisposition: 'OUT_OF_CYCLE' }))
        expect(assessmentSummaryLines({
            controls: [{ type: 'PLANNED_UPDATE', description: 'next release' }],
            residualRiskAcceptability: 'NOT_ACCEPTABLE',
            residualRiskRationale: 'Fixed in 2.5.',
            riskFileReference: 'SRMR-014'
        })).toEqual([
            'Risk control: Planned update (not yet in place): next release',
            'Residual risk conclusion: Not acceptable (uncontrolled risk)',
            'Update plan: Out-of-cycle update, as soon as possible',
            'Residual risk rationale: Fixed in 2.5.',
            'Risk file reference: SRMR-014'
        ])
    })
})

describe('the update plan (FDAW-218 T-12)', () => {
    const PLANS = ['NOT_NEEDED', 'REGULAR_CYCLE', 'OUT_OF_CYCLE']
    const legacyNa = { residualRiskAcceptability: 'NOT_ACCEPTABLE', residualRiskRationale: 'r' }

    it('the options and labels, in enum order; the notes', () => {
        expect(PATCH_DISPOSITION_OPTIONS).toEqual([
            { label: 'No update needed', value: 'NOT_NEEDED' },
            { label: 'Regular update cycle', value: 'REGULAR_CYCLE' },
            { label: 'Out-of-cycle update, as soon as possible', value: 'OUT_OF_CYCLE' }
        ])
        expect(CONTROL_TYPE_PICKER_VALUES).toEqual(['DESIGN', 'COMPENSATING', 'LABELING'])
        expect(UPDATE_PLAN_LOCKED_NOTE).toBe('An uncontrolled residual risk needs an out-of-cycle update.')
        expect(UPDATE_PLAN_NOT_NEEDED_NOTE).toBe('Say why in the rationale.')
    })

    it.each([null, 'ACCEPTABLE', 'NOT_ACCEPTABLE'])('effectivePatchDisposition over %s and every stored plan (as T-2)', (a) => {
        for (const stored of [null, ...PLANS]) {
            expect(effectivePatchDisposition(a, stored)).toBe(a === 'NOT_ACCEPTABLE' ? 'OUT_OF_CYCLE' : stored)
        }
        expect(effectivePatchDisposition(a, undefined)).toBe(a === 'NOT_ACCEPTABLE' ? 'OUT_OF_CYCLE' : null)
    })

    it('a legacy Not acceptable record shows Out-of-cycle, stores none, and an untouched save sends no plan', () => {
        const f = assessmentFormOf(legacyNa)
        expect(f.patchDisposition).toBe('OUT_OF_CYCLE')
        expect(f.storedPatchDisposition).toBeNull()
        expect('patchDisposition' in assessmentInputOf(assessmentFormOf(legacyNa), assessmentFormOf(legacyNa))).toBe(false)
        // other fields edited: still no plan
        const edited = { ...assessmentFormOf(legacyNa), residualRiskRationale: 'other' }
        expect(assessmentInputOf(assessmentFormOf(legacyNa), edited)).toEqual({ residualRiskRationale: 'other' })
    })

    it('F-2: the legacy record moved to Acceptable with the shown plan kept sends both keys', () => {
        const initial = assessmentFormOf(legacyNa)
        const f = assessmentFormOf(legacyNa)
        f.residualRiskAcceptability = 'ACCEPTABLE'
        applyUpdatePlanRule(f)
        expect(f.patchDisposition).toBe('OUT_OF_CYCLE')
        expect(assessmentInputOf(initial, f)).toEqual({ residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'OUT_OF_CYCLE' })
    })

    it('a stored Acceptable + Out-of-cycle record, changed to Not acceptable and back, sends no plan', () => {
        const rec = { residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'OUT_OF_CYCLE' }
        const initial = assessmentFormOf(rec)
        expect(initial.storedPatchDisposition).toBe('OUT_OF_CYCLE')
        const f = assessmentFormOf(rec)
        f.residualRiskAcceptability = 'NOT_ACCEPTABLE'
        applyUpdatePlanRule(f)
        f.residualRiskAcceptability = 'ACCEPTABLE'
        applyUpdatePlanRule(f)
        expect('patchDisposition' in assessmentInputOf(initial, f)).toBe(false)
        // a stored plan equal to the shown one sends nothing; a different one is sent
        const regular = assessmentFormOf({ residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'REGULAR_CYCLE' })
        expect(assessmentInputOf(regular, { ...regular })).toEqual({})
        expect(assessmentInputOf(regular, { ...regular, patchDisposition: 'NOT_NEEDED' })).toEqual({ patchDisposition: 'NOT_NEEDED' })
    })

    it('shownAssessmentForm keeps storedPatchDisposition from initial, and the initial plan for a hidden state', () => {
        const initial = assessmentFormOf({ residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'REGULAR_CYCLE' })
        const edited = form({ residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'NOT_NEEDED', storedPatchDisposition: 'X' })
        expect(shownAssessmentForm(initial, edited, 'EXPLOITABLE').storedPatchDisposition).toBe('REGULAR_CYCLE')
        expect(shownAssessmentForm(initial, edited, 'EXPLOITABLE').patchDisposition).toBe('NOT_NEEDED')
        for (const state of ['NOT_AFFECTED', 'RESOLVED', 'IN_TRIAGE']) {
            const shown = shownAssessmentForm(initial, edited, state)
            expect(shown.patchDisposition).toBe('REGULAR_CYCLE')
            expect(shown.storedPatchDisposition).toBe('REGULAR_CYCLE')
            expect(assessmentInputOf(initial, shown)).toEqual({})
        }
    })

    it('a new form with Not acceptable gets Out-of-cycle and sends both keys', () => {
        const f = form({ residualRiskAcceptability: 'NOT_ACCEPTABLE' })
        applyUpdatePlanRule(f)
        expect(f.patchDisposition).toBe('OUT_OF_CYCLE')
        expect(updatePlanLocked(f)).toBe(true)
        expect(assessmentInputOf(emptyAssessmentForm(), f))
            .toEqual({ residualRiskAcceptability: 'NOT_ACCEPTABLE', patchDisposition: 'OUT_OF_CYCLE' })
        expect(emptyAssessmentForm().patchDisposition).toBeNull()
        expect(emptyAssessmentForm().storedPatchDisposition).toBeNull()
    })

    it('the rule: No update needed to Not acceptable gives Out-of-cycle; to no conclusion clears it; Acceptable keeps any', () => {
        const f = form({ residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'NOT_NEEDED' })
        f.residualRiskAcceptability = 'NOT_ACCEPTABLE'
        applyUpdatePlanRule(f)
        expect(f.patchDisposition).toBe('OUT_OF_CYCLE')
        const g = form({ residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'NOT_NEEDED' })
        g.residualRiskAcceptability = null
        applyUpdatePlanRule(g)
        expect(g.patchDisposition).toBeNull()
        const h = form({ residualRiskAcceptability: null, patchDisposition: 'REGULAR_CYCLE' })
        applyUpdatePlanRule(h)
        expect(h.patchDisposition).toBe('REGULAR_CYCLE')
        for (const p of PLANS) {
            const k = form({ residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: p })
            applyUpdatePlanRule(k)
            expect(k.patchDisposition).toBe(p)
            expect(updatePlanLocked(k)).toBe(false)
        }
        expect(updatePlanLocked(form())).toBe(false)
    })

    it('updatePlanOptions: all three for Acceptable, no No update needed without a conclusion, Out-of-cycle only for Not acceptable', () => {
        expect(updatePlanOptions('ACCEPTABLE').map(o => o.value)).toEqual(PLANS)
        expect(updatePlanOptions(null).map(o => o.value)).toEqual(['REGULAR_CYCLE', 'OUT_OF_CYCLE'])
        expect(updatePlanOptions('NOT_ACCEPTABLE')).toEqual([{ label: 'Out-of-cycle update, as soon as possible', value: 'OUT_OF_CYCLE' }])
    })

    it('controlTypeOptions offers a planned update only to a row that holds one, with the new label', () => {
        expect(controlTypeOptions(null).map(o => o.value)).toEqual(['DESIGN', 'COMPENSATING', 'LABELING'])
        expect(controlTypeOptions('DESIGN').map(o => o.value)).toEqual(['DESIGN', 'COMPENSATING', 'LABELING'])
        expect(controlTypeOptions('PLANNED_UPDATE')).toEqual([
            { label: 'Design', value: 'DESIGN' },
            { label: 'Compensating', value: 'COMPENSATING' },
            { label: 'Labeling', value: 'LABELING' },
            { label: 'Planned update (not yet in place)', value: 'PLANNED_UPDATE' }
        ])
    })

    it('the summary lines name the conclusion and the effective update plan', () => {
        expect(assessmentSummaryLines({ residualRiskAcceptability: 'ACCEPTABLE', patchDisposition: 'REGULAR_CYCLE' }))
            .toEqual(['Residual risk conclusion: Acceptable (controlled risk)', 'Update plan: Regular update cycle'])
        expect(assessmentSummaryLines({ residualRiskAcceptability: 'ACCEPTABLE' }))
            .toEqual(['Residual risk conclusion: Acceptable (controlled risk)'])
        expect(assessmentSummaryLines({ residualRiskAcceptability: 'NOT_ACCEPTABLE' }))
            .toEqual(['Residual risk conclusion: Not acceptable (uncontrolled risk)', 'Update plan: Out-of-cycle update, as soon as possible'])
        expect(ASSESSMENT_GAP_LABELS.RESIDUAL_RISK_ACCEPTABILITY).toBe('residual risk conclusion')
    })
})

describe('withdrawing a conclusion (FDAW-219 T-8)', () => {
    const form = (patch: Record<string, unknown>) => ({ ...emptyAssessmentForm(), ...patch })

    it('hasConclusion: each conclusion field alone is one; empty or blank is none', () => {
        expect(hasConclusion(form({ residualRiskAcceptability: 'ACCEPTABLE' }))).toBe(true)
        expect(hasConclusion(form({ residualRiskAcceptability: 'NOT_ACCEPTABLE' }))).toBe(true)
        expect(hasConclusion(form({ residualRiskRationale: 'Isolated network.' }))).toBe(true)
        expect(hasConclusion(form({ riskFileReference: 'SRMR-014 4.2' }))).toBe(true)
        expect(hasConclusion(form({ patchDisposition: 'REGULAR_CYCLE' }))).toBe(true)
        expect(hasConclusion(form({ storedPatchDisposition: 'NOT_NEEDED' }))).toBe(true)
        expect(hasConclusion(emptyAssessmentForm())).toBe(false)
        expect(hasConclusion(form({ residualRiskRationale: '   ', riskFileReference: ' \n ' }))).toBe(false)
        expect(hasConclusion(form({ discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'LOW' }))).toBe(false)
        expect(hasConclusion(null)).toBe(false)
        expect(hasConclusion(assessmentFormOf({ residualRiskAcceptability: 'ACCEPTABLE' }))).toBe(true)
        expect(hasConclusion(assessmentFormOf({}))).toBe(false)
    })

    it('the summary lines put the withdrawal first, by name or by a user', () => {
        expect(assessmentSummaryLines({
            discoveryMethod: 'SBOM_ANALYSIS',
            conclusionWithdrawal: { reason: 'wrong scope', withdrawnBy: 'u-1', withdrawnByName: 'Ana' }
        })).toEqual(['Residual risk conclusion withdrawn by Ana: wrong scope', 'Discovery method: SBOM analysis'])
        expect(assessmentSummaryLines({ conclusionWithdrawal: { reason: 'wrong scope', withdrawnBy: 'u-1', withdrawnByName: null } }))
            .toEqual(['Residual risk conclusion withdrawn by a user: wrong scope'])
        expect(assessmentSummaryLines({ conclusionWithdrawal: null })).toEqual([])
    })
})

describe('who concluded, and confirming a carried conclusion (FDAW-220 T-11)', () => {
    const AT = '2026-12-03T10:15:30.123456Z'
    const rec = (over: Partial<ConclusionRecord> = {}): ConclusionRecord => ({
        concludedBy: { user: 'u-1', name: 'Dana Analyst' },
        concludedByKind: 'USER',
        concludedAt: AT,
        derived: false,
        reconfirmationNeeded: false,
        ...over
    })

    it('reconfirm sends an unchanged acceptability; without it nothing is sent', () => {
        const initial = form({ residualRiskAcceptability: 'ACCEPTABLE' })
        const same = form({ residualRiskAcceptability: 'ACCEPTABLE' })
        expect(assessmentInputOf(initial, same, true)).toEqual({ residualRiskAcceptability: 'ACCEPTABLE' })
        expect(assessmentInputOf(initial, same, false)).toEqual({})
        expect(assessmentInputOf(initial, same)).toEqual({})
        expect(assessmentInputOf(form(), form(), true)).toEqual({})
    })

    it('formatConcludedAt prints the minute in UTC', () => {
        expect(formatConcludedAt(AT)).toBe('2026-12-03 10:15 UTC')
    })

    it('concluderText names each kind', () => {
        expect(concluderText(rec({ concludedBy: null, concludedByKind: 'API_KEY' }))).toBe('an API key')
        expect(concluderText(rec({ concludedBy: null, concludedByKind: 'AUTOMATED' }))).toBe('automation')
        expect(concluderText(rec({ concludedBy: null, concludedByKind: 'UNKNOWN' }))).toBe('an unknown user')
        expect(concluderText(rec())).toBe('Dana Analyst')
        expect(concluderText(rec({ concludedBy: { user: 'u-1', name: null } }))).toBe('a user')
        expect(concluderText(rec({ concludedBy: { user: 'u-1', name: null }, derived: true }))).toBeNull()
        expect(concluderText(null)).toBeNull()
    })

    it('conclusionStampText: stored, derived and none', () => {
        expect(conclusionStampText(rec())).toBe('Concluded by Dana Analyst, 2026-12-03 10:15 UTC')
        expect(conclusionStampText(rec({ concludedBy: { user: 'u-1', name: null } })))
            .toBe('Concluded by a user, 2026-12-03 10:15 UTC')
        expect(conclusionStampText(rec({ concludedBy: null, concludedByKind: 'API_KEY' })))
            .toBe('Concluded by an API key, 2026-12-03 10:15 UTC')
        expect(conclusionStampText(rec({ concludedBy: { user: 'u-1', name: null }, derived: true })))
            .toBe('Concluded 2026-12-03 10:15 UTC (derived from history)')
        expect(conclusionStampText(rec({ concludedBy: null, concludedByKind: 'API_KEY', derived: true })))
            .toBe('Concluded by an API key, 2026-12-03 10:15 UTC (derived from history)')
        expect(conclusionStampText(null)).toBeNull()
        expect(conclusionStampText(undefined)).toBeNull()
    })

    it('conclusionCarriedText names the concluder, or says derived from history', () => {
        expect(conclusionCarriedText(rec({ concludedBy: null, concludedByKind: 'AUTOMATED', derived: true })))
            .toBe('Residual risk conclusion carried from 2026-12-03 10:15 UTC (automation). The finding became'
                + ' exploitable again after it was recorded: confirm or change it.')
        expect(conclusionCarriedText(rec({ concludedBy: { user: 'u-1', name: null }, derived: true })))
            .toContain('(derived from history)')
    })

    it('conclusionCarried: the server flag, or this save making a concluded record exploitable again', () => {
        expect(conclusionCarried({ analysisState: 'EXPLOITABLE', conclusionRecord: rec({ reconfirmationNeeded: true }) },
            'EXPLOITABLE')).toBe(true)
        expect(conclusionCarried({ analysisState: 'NOT_AFFECTED', conclusionRecord: rec() }, 'EXPLOITABLE')).toBe(true)
        expect(conclusionCarried({ analysisState: 'NOT_AFFECTED', conclusionRecord: rec() }, 'NOT_AFFECTED')).toBe(false)
        expect(conclusionCarried({ analysisState: 'EXPLOITABLE', conclusionRecord: rec() }, 'EXPLOITABLE')).toBe(false)
        expect(conclusionCarried({ analysisState: 'NOT_AFFECTED' }, 'EXPLOITABLE')).toBe(false)
        expect(conclusionCarried(null, 'EXPLOITABLE')).toBe(false)
    })

    it('the three texts hold none of the banned words', () => {
        const banned = /signed|approved|authorized|\bSign\b|critical|Known unacceptable|reportable/i
        for (const t of [conclusionStampText(rec()), conclusionCarriedText(rec()), 'Confirm this residual risk conclusion now',
            conclusionStampText(rec({ derived: true, concludedBy: null, concludedByKind: 'UNKNOWN' }))]) {
            expect(t).not.toMatch(banned)
        }
    })
})

describe('cleanControls', () => {
    it('trims and drops only rows with neither a type nor a description', () => {
        expect(cleanControls([row(null, ''), row(null, ' d '), row('DESIGN', '')]))
            .toEqual([row(null, 'd'), row('DESIGN', '')])
        expect(cleanControls(null)).toEqual([])
    })
})

describe('validateControls', () => {
    const valid = (n: number) => Array.from({ length: n }, (_, i) => row('DESIGN', `control ${i}`))

    it('11 rows: the count text', () => {
        expect(validateControls(valid(11))).toBe('controls: at most 10 controls per assessment')
    })

    it('a row without a type', () => {
        expect(validateControls([row(null, 'described')])).toBe('control type is required')
    })

    it('a row with a type and a blank description', () => {
        expect(validateControls([row('DESIGN', '  ')])).toBe('control description is required')
    })

    it('10 valid rows: null', () => {
        expect(validateControls(valid(10))).toBeNull()
    })

    it('fully empty rows do not count', () => {
        expect(validateControls([...valid(10), row(null, ' ')])).toBeNull()
    })
})

describe('canWriteFindingAnalysis', () => {
    const orgRow = (over: Record<string, unknown>) => ({ scope: 'ORGANIZATION', org: ORG, object: ORG, ...over })

    it('an ORGANIZATION row of the org with type ADMIN', () => {
        expect(canWriteFindingAnalysis([orgRow({ type: 'ADMIN', functions: [] })], ORG)).toBe(true)
    })

    it('READ_ONLY with the FINDING_ANALYSIS_WRITE function', () => {
        expect(canWriteFindingAnalysis([orgRow({ type: 'READ_ONLY', functions: ['FINDING_ANALYSIS_WRITE'] })], ORG)).toBe(true)
    })

    it('READ_WRITE without the function', () => {
        expect(canWriteFindingAnalysis([orgRow({ type: 'READ_WRITE', functions: ['RESOURCE'] })], ORG)).toBe(false)
    })

    it('the function on a row of another org', () => {
        const other = { scope: 'ORGANIZATION', org: 'org-2', object: 'org-2', type: 'READ_ONLY', functions: ['FINDING_ANALYSIS_WRITE'] }
        expect(canWriteFindingAnalysis([other], ORG)).toBe(false)
    })

    it('the function on a COMPONENT row', () => {
        const component = { scope: 'COMPONENT', org: ORG, object: 'comp-1', type: 'ADMIN', functions: ['FINDING_ANALYSIS_WRITE'] }
        expect(canWriteFindingAnalysis([component], ORG)).toBe(false)
    })

    it('null permissions', () => {
        expect(canWriteFindingAnalysis(null, ORG)).toBe(false)
    })
})

describe('edition, record fill and history lines', () => {
    it('the fields are offered on Pro only; an unknown edition is treated as CE', () => {
        expect(assessmentFieldsAvailable('SAAS')).toBe(true)
        expect(assessmentFieldsAvailable('OSS')).toBe(false)
        expect(assessmentFieldsAvailable(undefined)).toBe(false)
        expect(assessmentFieldsAvailable('')).toBe(false)
    })

    it('a record fills the form; a record without the fields reads as empty', () => {
        expect(assessmentFormOf({ discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'LOW', controls: [{ type: 'DESIGN', description: 'd' }] }))
            .toEqual(form({ discoveryMethod: 'SBOM_ANALYSIS', riskLevel: 'LOW', controls: [row('DESIGN', 'd')] }))
        expect(assessmentFormOf({ analysisState: 'NOT_AFFECTED' })).toEqual(emptyAssessmentForm())
    })

    it('a history entry names the fields by their labels', () => {
        expect(assessmentSummaryLines({
            discoveryMethod: 'SUPPLIER_NOTIFICATION',
            riskLevel: 'NEGLIGIBLE',
            controls: [{ type: 'PLANNED_UPDATE', description: 'next release' }]
        })).toEqual([
            'Discovery method: Supplier notification',
            'Risk level: Negligible',
            'Risk control: Planned update (not yet in place): next release'
        ])
        expect(assessmentSummaryLines({ state: 'IN_TRIAGE', controls: [] })).toEqual([])
    })
})

describe('FDAW-226 T-11: the awareness date', () => {
    const REC = (over: Partial<A.AwarenessRecord> = {}): A.AwarenessRecord => ({ at: '2026-11-20T00:00:00.000000Z',
        source: 'MANUAL', reason: 'Supplier email', derived: false, firstSeenAt: '2026-10-01T08:00:00.000000Z',
        firstSeenSource: 'FIRST_ATTRIBUTED', laterThanFirstSeen: false, ...over })

    it('labels exactly the seven sources', () => {
        expect(A.AWARENESS_SOURCE_LABELS).toEqual({
            FIRST_ATTRIBUTED: 'First seen on this device',
            SUPPLIER_VEX_RECEIVED: 'Supplier VEX received',
            OWN_VEX_RECEIVED: 'Own VEX received',
            FIRST_RECORDED: 'First recorded in ReARM',
            ADVISORY_PUBLISHED: 'Advisory published',
            MANUAL: 'Edited',
            LEGACY_ESTIMATED: 'Estimated (recorded before awareness tracking)'
        })
    })

    it('awarenessText, awarenessLaterText and awarenessNotAcceptableText', () => {
        expect(A.awarenessText(REC())).toBe('Aware since 2026-11-20')
        expect(A.awarenessText(null)).toBeNull()
        expect(A.awarenessLaterText(REC())).toBeNull()
        expect(A.awarenessLaterText(REC({ laterThanFirstSeen: true })))
            .toBe('Later than ReARM first saw this finding (2026-10-01)')
        expect(A.awarenessNotAcceptableText(REC())).toBe('Aware since 2026-11-20. Correct it if you learned of this earlier.')
        expect(A.awarenessNotAcceptableText(undefined)).toBeNull()
        expect(A.MAX_AWARENESS_REASON_LENGTH).toBe(512)
    })

    it('advisoryHint', () => {
        expect(A.advisoryHint(REC(), '2026-11-10T00:00:00Z'))
            .toEqual({ text: 'Advisory published 2026-11-10, 10 days earlier', disclosed: null, date: '2026-11-10' })
        expect(A.advisoryHint(REC(), '2026-09-01T12:00:00Z')).toEqual({
            text: 'Advisory published 2026-09-01, 80 days earlier',
            disclosed: 'Publicly disclosed 2026-09-01; an auditor may ask why awareness is later.',
            date: '2026-09-01'
        })
        expect(A.advisoryHint(REC(), '2026-11-25T00:00:00Z')).toBeNull()
        expect(A.advisoryHint(REC(), '2026-11-20T23:00:00Z')).toBeNull()
        expect(A.advisoryHint(REC(), null)).toBeNull()
        expect(A.advisoryHint(null, '2026-11-10T00:00:00Z')).toBeNull()
    })

    describe('awarenessDateDisabled across zones (round 2, F-5)', () => {
        let saved: string | undefined
        beforeEach(() => { saved = process.env.TZ })
        afterEach(() => { if (saved === undefined) delete process.env.TZ; else process.env.TZ = saved })
        const cell = (y: number, m: number, d: number) => new Date(y, m - 1, d).getTime()
        const cases: Array<[string, number, string, Array<[number, number, number, boolean]>]> = [
            ['Asia/Tokyo', -540, '2026-12-03T20:00:00Z', [[2026, 12, 3, false], [2026, 12, 4, true]]],
            ['America/New_York', 300, '2026-12-04T03:30:00Z', [[2026, 12, 4, false], [2026, 12, 5, true]]],
            ['UTC', 0, '2026-12-03T10:00:00Z', [[2026, 12, 3, false], [2026, 12, 4, true]]]
        ]
        it.each(cases)('%s', (zone, offset, now, cells) => {
            process.env.TZ = zone
            expect(new Date(2026, 11, 4).getTimezoneOffset()).toBe(offset)
            for (const [y, m, d, disabled] of cells) {
                expect(A.awarenessDateDisabled(cell(y, m, d), Date.parse(now)), `${y}-${m}-${d}`).toBe(disabled)
            }
        })
    })

    it('assessmentSummaryLines of an entry with awarenessEdit, with and without a name', () => {
        const entry = { awarenessAt: '2026-08-01T00:00:00.000000Z', awarenessSource: 'MANUAL', awarenessReason: 'Minutes',
            awarenessEdit: { editedBy: 'u1', editedByName: 'Ana' } }
        expect(A.assessmentSummaryLines(entry)).toEqual(['Awareness date changed to 2026-08-01 by Ana: Minutes'])
        expect(A.assessmentSummaryLines({ ...entry, awarenessEdit: { editedBy: 'u1', editedByName: null } }))
            .toEqual(['Awareness date changed to 2026-08-01 by a user: Minutes'])
        expect(A.assessmentSummaryLines({ ...entry, awarenessEdit: null })).toEqual([])
        expect(A.assessmentSummaryLines({ ...entry, awarenessEdit: { editedBy: 'u1', editedByName: 'Ana' },
            conclusionWithdrawal: { reason: 'x', withdrawnByName: 'Bo' } })[1])
            .toBe('Awareness date changed to 2026-08-01 by Ana: Minutes')
    })

    it('none of the new texts holds a banned word (FDAW-214 list)', () => {
        const banned = /signed|approved|authorized|\bSign\b|critical|Known unacceptable|reportable/i
        const r = REC({ laterThanFirstSeen: true })
        const texts = [...Object.values(A.AWARENESS_SOURCE_LABELS), A.AWARENESS_EDIT_TITLE, A.AWARENESS_EDIT_TEXT,
            A.awarenessText(r), A.awarenessLaterText(r), A.awarenessNotAcceptableText(r),
            A.advisoryHint(r, '2026-01-01T00:00:00Z')?.text, A.advisoryHint(r, '2026-01-01T00:00:00Z')?.disclosed]
        for (const t of texts) expect(t).not.toMatch(banned)
    })
})
