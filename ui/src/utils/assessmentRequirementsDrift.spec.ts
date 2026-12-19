import { describe, it, expect } from 'vitest'
import { existsSync, readFileSync } from 'fs'
import { fileURLToPath } from 'url'

// FDAW-231 T-10: the UI's copy of the requirement table is byte-equal to the file the Pro backend pins
// (AssessmentRequirementsTest). The Pro file lives in the sibling rearm-core checkout, or where
// REARM_PRO_ASSESSMENT_TABLE points: absent, the check reports SKIPPED rather than a silent pass (the
// schemaDriftSupport precedent).
const COPY = fileURLToPath(new URL('../constants/assessmentRequirements.json', import.meta.url))
const PRO = process.env.REARM_PRO_ASSESSMENT_TABLE || fileURLToPath(new URL(
    '../../../../rearm-core/backend/src/test/resources/assessment/assessment-requirements.json', import.meta.url))
const proTable = existsSync(PRO)

describe('the assessment requirement table copy (FDAW-231 T-10)', () => {
    it.runIf(proTable)('is byte-equal to the Pro pin', () => {
        expect(readFileSync(COPY).equals(readFileSync(PRO))).toBe(true)
    })
})
