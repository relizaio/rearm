import { describe, expect, it } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

// TPF-378 (TPF-352 child 3, T-4563): the docs page says what the UI and the server do for links that
// follow a branch or feature set, in the sentences the design fixed, once each.
const page = readFileSync(fileURLToPath(new URL('../../../documentation_site/docs/workflows/threat-models.md', import.meta.url)), 'utf8')
const count = (needle: string): number => page.split(needle).length - 1

const SENTENCES = [
    '### Links that follow a branch or feature set {#branch-links}',
    'A **Describes** link starts either at one release of the document or at a branch of the document\'s component (on a product: a feature set).',
    'A branch link is always the current one: it stands for the newest release of the branch that has reached the lifecycle chosen on the link. When a newer release reaches that lifecycle, the link moves to it by itself. No history of what a branch link resolved to is kept.',
    'A release has reached a lifecycle when it is at that lifecycle or at a later one. A cancelled, rejected or pending release never counts. A release past general availability still counts. While no release of the branch has reached the lifecycle, the link describes nothing.',
    '"Newest" is the release created last, not the highest version',
    'A branch link and a release link from the same branch may describe the same target; both are shown. A **Derived from** link always starts at one release.',
    'Add a branch link on the page of the branch or feature set: the link icon opens its links. To change the range or the lifecycle, click **Change** and save; the old link is archived and the new one takes its place.',
    'A link that follows a branch is marked with the branch or feature set it comes from; under **Described by** it shows the release it stands for now, "via feature set X".',
    'A link is marked "superseded by release N" on a release once a newer release of the same branch has reached the link\'s lifecycle; N is the newest such release. For a release link that lifecycle is always Assembled: the link stays with its release and keeps the mark. For a branch link it is the lifecycle chosen on the link: the link has moved to release N.',
    'With a lifecycle other than Assembled the two kinds can differ on the same release. Take a branch link with General availability chosen, release 1.0.0 at General availability and a newer release 1.1.0 that is only Assembled. The branch link still stands for 1.0.0 and shows there without a mark; on 1.1.0 it shows as "not in effect for this release". A release link of 1.0.0 is already marked "superseded by release 1.1.0".',
    'With a link from the feature set instead, left at the default lifecycle, Assembled, release 1.1.0 would take the link over as soon as it reaches Assembled, and release 1.0.0 would show it as superseded by release 1.1.0.',
    'A release link belongs to the release it was added on: a new release of the document starts without release links. A branch link follows the newest release that has reached its lifecycle instead, and ReARM keeps no history of which release it stood for earlier.',
    'A branch or feature set holds at most 200 live links of its own, of which at most 10 are ranges.'
]

describe('the docs page of release references (T-4563)', () => {
    it.each(SENTENCES.map(s => [s.slice(0, 60), s]))('holds "%s" once', (_name, sentence) => {
        expect(count(sentence)).toBe(1)
    })
    it('no longer says the old sentence of the superseded mark', () => {
        expect(page).not.toContain('no longer the newest assembled release')
    })
    it('uses "standing" only for the open-ended range, as before (three occurrences on two lines)', () => {
        expect(page.match(/standing/gi)).toHaveLength(3)
    })
    it('keeps its marker line', () => {
        expect(page.startsWith('---\nsidebarDepth: 2\n---\n\n# Threat Models and System Models\n\n::: warning ReARM Pro only\n')).toBe(true)
    })
    it('names no private repository, edition internals or internal host', () => {
        const added = SENTENCES.join('\n')
        expect(added).not.toMatch(/rearm-saas|rearm-core|reliza\.|\.local|internal/i)
    })
})
