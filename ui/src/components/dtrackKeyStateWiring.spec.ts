import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * FDAW-511 architecture test 14: how OrgIntegrations uses utils/dtrackKeyState. The component is never mounted in
 * tests, so its source is read (the emailHiddenCharacterWiring.spec.ts pattern).
 */
const orgIntegrations = readFileSync(fileURLToPath(new URL('./OrgIntegrations.vue', import.meta.url)), 'utf8')

/** The source text of a top-level function, from its header to the next top-level `}` line. */
function body (source: string, header: RegExp): string {
    const m = header.exec(source)
    expect(m, String(header)).not.toBeNull()
    const start = m!.index
    const end = source.indexOf('\n}\n', start)
    return source.slice(start, end + 3)
}

describe('FDAW-511 Dependency-Track key state wiring', () => {
    it('reads the key state through the shared loader and imports the helpers', () => {
        expect(orgIntegrations).toContain("import { dtrackCardStatus, syncAnswer, DtrackKeyState } from '@/utils/dtrackKeyState'")
        // FDAW-583 (R-4): one loader for the org page and the release page, no inline query here
        expect(orgIntegrations).toContain("import { fetchDtrackKeyState } from '@/utils/dtrackKeyStateQuery'")
        expect(orgIntegrations).not.toContain('query dependencyTrackKeyState')
        const load = body(orgIntegrations, /async function loadDtrackKeyState\(cachePolicy: FetchPolicy\) \{/)
        expect(load).toContain('dtrackKeyState.value = await fetchDtrackKeyState(orguuid.value, cachePolicy)')
    })

    it('reads the card pill and the row from dtrackCardStatus for DEPENDENCYTRACK', () => {
        const label = body(orgIntegrations, /function cardStatusLabel\(card: CardConfig\): string \{/)
        expect(label).toContain("if (card.id === 'DEPENDENCYTRACK') return dtrackCardStatus(dtrackKeyState.value).label")
        const cls = body(orgIntegrations, /function cardStatusClass\(card: CardConfig\): string \{/)
        expect(cls).toContain("if (card.id === 'DEPENDENCYTRACK') return dtrackCardStatus(dtrackKeyState.value).pillClass")
        expect(orgIntegrations).toContain('data-testid="dtrack-key-refused"')
        expect(orgIntegrations).toContain("dtrackCardStatus(dtrackKeyState).dotClass")
    })

    it('answers Synchronize from the key state, never with the old success text', () => {
        const sync = body(orgIntegrations, /async function syncDtrackProjects\(\) \{/)
        expect(sync).not.toContain('Successfully synchronized.')
        expect(sync).toContain("loadDtrackKeyState('network-only')")
        expect(sync).toContain('syncAnswer(')
        const catchPart = sync.slice(sync.indexOf('} catch'))
        expect(catchPart).toContain('commonFunctions.parseGraphQLError(err.message)')
        const reupload = body(orgIntegrations, /async function forceReuploadDtrack\(\) \{/)
        const reuploadCatch = reupload.slice(reupload.indexOf('} catch'))
        expect(reuploadCatch).toContain('commonFunctions.parseGraphQLError(err.message)')
        expect(reuploadCatch).toContain("loadDtrackKeyState('network-only')")
    })

    it('keeps the add modal open on an error', () => {
        const add = body(orgIntegrations, /async function onAddBaseIntegration\(type: string\) \{/)
        expect(add).not.toContain('finally')
        const close = add.indexOf('showDtModal.value = false')
        expect(close).toBeGreaterThan(-1)
        expect(close).toBeLessThan(add.indexOf('} catch'))
        expect(add.slice(add.indexOf('} catch'))).toContain("createIntegrationObject.value.secret = ''")
    })
})
