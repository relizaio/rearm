import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Wiring guard for the Actual and Plan totals in the instance page header (TPF-324). InstanceView is
 * never mounted in tests, so this reads its template (comments stripped); the rows themselves run in
 * InstancePosture.spec.ts and utils/instancePosture.spec.ts.
 */
function templateOf (file: string): string {
    const source = readFileSync(fileURLToPath(new URL(file, import.meta.url)), 'utf8')
    return parseSfc(source).descriptor.template!.content.replace(/<!--[\s\S]*?-->/g, '')
}

const template = templateOf('./InstanceView.vue')

/** The mainControls block: from its opening tag to the div that closes it, counting nested divs. */
function mainControlsBlock (): string {
    const start = template.indexOf('<div class="mainControls">')
    if (start < 0) return ''
    const tags = /<div\b|<\/div>/g
    tags.lastIndex = start
    let depth = 0
    let match: RegExpExecArray | null
    while ((match = tags.exec(template)) !== null) {
        depth += match[0] === '</div>' ? -1 : 1
        if (depth === 0) return template.slice(start, match.index + match[0].length)
    }
    return ''
}

describe('InstanceView places the header totals (TPF-324)', () => {
    it('T-3014 one instance-posture tag, after the title inside mainControls, bound to the page instance and its children', () => {
        expect(template.match(/<instance-posture[\s>/]/g) || []).toHaveLength(1)
        const block = mainControlsBlock()
        expect(block).not.toBe('')
        const titleEnd = block.indexOf('</h4>')
        const tagAt = block.search(/<instance-posture[\s>/]/)
        expect(titleEnd).toBeGreaterThan(0)
        expect(tagAt).toBeGreaterThan(titleEnd)
        const tag = block.slice(tagAt, block.indexOf('>', tagAt) + 1)
        expect(tag).toContain(':instance="updatedInstance"')
        expect(tag).toContain(':child-instances="props.childInstances"')
    })

    it('T-3014 the instances list draws no header totals and reads no summary', () => {
        const listSource = readFileSync(fileURLToPath(new URL('./InstancesOfOrg.vue', import.meta.url)), 'utf8')
        expect(listSource).not.toContain('<instance-posture')
        expect(listSource).not.toContain('InstancePosture')
        expect(listSource).not.toContain('metricsActual')
    })
})
