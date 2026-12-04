// FDAW-214 3.3 (panel 4; panel 3 section 4 "Banned words"): the words no assessment, package or record-of-review
// copy may hold, and the exemptions a person decided. Only specs import this module (bannedWords.spec.ts); the
// server's twin is rearm-saas AssessmentCopyBannedWordsTest, and a change to either list is made in both.

/** Words no assessment, package or record-of-review copy may hold (panel 4; panel 3 section 4). */
export const BANNED_WORDS: readonly string[] = ['signed', 'approved', 'authorized', 'Sign', 'critical',
    'Known unacceptable', 'reportable']

/** One exemption: every occurrence of `text` is blanked out before the copy at `where` is checked. */
export interface BannedWordExemption { where: string, text: string, reason: string }

const STATUTE_HELP = 'FD&C Act 524B(b)(2): a regular cycle covers (A) known unacceptable vulnerabilities; out of cycle '
    + 'covers (B) critical vulnerabilities that could cause uncontrolled risks.'

/** 3.3.2 of the FDAW-214 design, plus the fifth row decided by the operator (214-EXEMPT); a new entry is an
 * operator decision. */
export const BANNED_WORD_EXEMPTIONS: readonly BannedWordExemption[] = [
    {
        where: 'ui/src/constants/vulnAnalysisFieldHelp.ts FIELD_HELP.patchDisposition',
        text: STATUTE_HELP,
        reason: 'A statute citation in help text: panel 3\'s decided Update plan help text, word for word ("Statute '
            + 'citations go in help text only"), built by FDAW-218.',
    },
    {
        where: 'documentation_site/docs/workflows/fda-residual-risk-and-update-plan.md',
        text: STATUTE_HELP,
        reason: 'Page C quotes the decided help text once, so the page and the screen agree.',
    },
    {
        where: 'ui/src/utils/fdaLabels.ts ARTIFACT_TYPE_LABELS.SIGNED_PAYLOAD',
        text: 'Signed payload',
        reason: 'A ReARM-wide artifact type (a cryptographically signed file), not a statement about the review record.',
    },
    {
        // 214-EXEMPT (operator, 2026-12-04, answer (a) to the FDAW-214 r1 park): the same ReARM-wide label as the row
        // above, on a second screen: the package settings Raw artifacts type picker builds its options at load time
        // from ARTIFACT_TYPE_LABELS, so the label is found at this option's location too.
        where: 'ui/src/utils/packageSettings.ts PACKAGE_ARTIFACT_TYPE_OPTIONS.21.label',
        text: 'Signed payload',
        reason: 'A ReARM-wide artifact type (a cryptographically signed file), not a statement about the review record.',
    },
    {
        where: 'ui/src/utils/fdaLabels.ts HISTORY_SCOPE_LABELS.APPROVED_ENVIRONMENT',
        text: 'Approved environment',
        reason: 'A ReARM-wide History scope from approval policies, not a statement about the review record.',
    },
]

function escaped (s: string): string {
    return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

// 3.3.1: Sign is a whole word, case-sensitive; Known unacceptable takes any run of white space between its words,
// case-insensitive; every other entry is a whole word, case-insensitive.
function patternOf (word: string): RegExp {
    if (word === 'Sign') return /\bSign\b/
    return new RegExp('\\b' + word.split(/\s+/).map(escaped).join('\\s+') + '\\b', 'i')
}

const PATTERNS: readonly [string, RegExp][] = BANNED_WORDS.map(w => [w, patternOf(w)])

/** The banned entries `text` holds, in BANNED_WORDS order, after blanking each of `exempt`. */
export function bannedWordsIn (text: string, exempt: readonly string[] = []): string[] {
    let checked = text
    for (const e of exempt) {
        if (e) checked = checked.split(e).join(' '.repeat(e.length))
    }
    return PATTERNS.filter(([, re]) => re.test(checked)).map(([w]) => w)
}

/** The exempt texts that apply at one location id. */
export function exemptTextsAt (where: string): string[] {
    return BANNED_WORD_EXEMPTIONS.filter(e => e.where === where).map(e => e.text)
}
