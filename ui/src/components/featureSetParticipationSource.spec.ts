import { describe, expect, it } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

// T-1415: the participation view and its helper run no matcher of their own, read no properties under another gate,
// and have no HTML or link sink. Comments are stripped first (the branchViewInclusionWiring.spec.ts idiom).
const read = (rel: string): string => readFileSync(fileURLToPath(new URL(rel, import.meta.url)), 'utf8')
const stripComments = (text: string): string => text
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')

const BANNED = [
    'RegExp', 'safeRegexTest', 'deriveComponentStatus', 'deriveBranchStatus', 'pickStatus', 'dependencyPatterns',
    'propertyConditions', 'participationExcluded', 'v-html', 'innerHTML', 'outerHTML', 'insertAdjacentHTML', 'linkify',
    ':href', 'href:', 'sweetalert2', 'Swal', 'previewDependencyPattern', 'repositoryPropertyKeys', 'vcsRepositoryDetails',
    'VCS_REPOSITORY_PROPERTIES_QUERY', 'propertyPatternQueries', 'vcsRepository('
]

describe('the participation view and its helper (T-1415)', () => {
    for (const rel of ['./FeatureSetParticipation.vue', '../utils/featureSetParticipation.ts']) {
        it(`T-1415 ${rel} names none of the banned matchers, reads or sinks`, () => {
            const text = stripComments(read(rel))
            expect(text.length).toBeGreaterThan(1000)
            for (const word of BANNED) expect(text, word).not.toContain(word)
        })
    }

    it('T-1415 the old documents and the client exclusion rule are gone', () => {
        const queries = read('../utils/graphqlQueries.ts')
        expect(queries).toContain('FeatureSetParticipationOfComponent')
        expect(queries).not.toContain('FeatureSetsUsingComponent')
        expect(queries).not.toContain('FeatureSetsUsingBranch')
        expect(read('../utils/autoIntegrateInclusion.ts')).not.toContain('participationExcluded')
    })
})
