import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * FDAW-197 4.8: the FDA check tab of the release page, pinned on the source as releaseViewReadinessWiring.spec.ts
 * does: the tab exists, is not gated on the edition (D-4), and hands the release uuid to the panel.
 */
const source = readFileSync(fileURLToPath(new URL('./ReleaseView.vue', import.meta.url)), 'utf8')
const code = source.replace(/<!--[\s\S]*?-->/g, '')

function tabTag (): string {
    const start = code.indexOf('name="fdaCheck"')
    if (start < 0) throw new Error('no fdaCheck tab in ReleaseView.vue')
    const open = code.lastIndexOf('<n-tab-pane', start)
    return code.slice(open, code.indexOf('>', start) + 1)
}

function tabBody (): string {
    const start = code.indexOf('name="fdaCheck"')
    return code.slice(start, code.indexOf('</n-tab-pane>', start))
}

describe('the FDA check tab is wired into ReleaseView (FDAW-197 3.6)', () => {
    it('the tab exists with its test id and title', () => {
        expect(tabTag()).toMatch(/data-testid="release-fda-check-tab"/)
        expect(tabTag()).toMatch(/tab="FDA check"/)
    })

    it('is not gated on the edition', () => {
        expect(tabTag()).not.toMatch(/installationType/)
        expect(tabTag()).not.toMatch(/OSS|SAAS|CE/)
    })

    it('passes the release uuid to ReleaseFdaCheckPanel', () => {
        expect(tabBody()).toMatch(/<ReleaseFdaCheckPanel[^>]*:release-uuid="updatedRelease\.uuid"/)
        expect(code).toMatch(/import ReleaseFdaCheckPanel from '@\/components\/ReleaseFdaCheckPanel\.vue'/)
    })

    it('r2 T-5: the pane mounts the panel once (show:lazy), so a return to the tab keeps its answer and profile', () => {
        expect(tabTag()).toMatch(/display-directive="show:lazy"/)
    })
})
