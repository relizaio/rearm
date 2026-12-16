import { describe, it, expect } from 'vitest'
import { readFileSync, readdirSync, statSync } from 'fs'
import { join, relative } from 'path'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'
import graphqlQueries from '@/utils/graphqlQueries'

/**
 * Guard for the removed Clear Agent Data action of the instance view (TPF-302). The action reported
 * success and the agent data was still there after the reload, so it is removed until a working clear
 * exists. InstanceView is never mounted in tests, so this reads its source (comments stripped), the
 * instanceViewPostureWiring.spec.ts idiom. The view has one copy of the Deployed Component Releases
 * header for a standalone instance, a cluster's instance and the cluster drawer, so one check of the
 * source covers all three.
 */
const source = readFileSync(fileURLToPath(new URL('./InstanceView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const template = descriptor.template!.content.replace(/<!--[\s\S]*?-->/g, '')

function count (haystack: string, needle: string): number {
    return haystack.split(needle).length - 1
}

const SRC = fileURLToPath(new URL('..', import.meta.url))

function sourceFiles (dir: string): string[] {
    return readdirSync(dir).flatMap(f => {
        const p = join(dir, f)
        if (statSync(p).isDirectory()) return sourceFiles(p)
        return (f.endsWith('.vue') || f.endsWith('.ts')) && !f.endsWith('.spec.ts') ? [p] : []
    })
}

describe('InstanceView no longer offers Clear Agent Data (TPF-302)', () => {
    it('T-1924 the action, its handler and its texts are gone; the display stays', () => {
        // (a) the icon and the handler, under their name or title
        expect(template).not.toMatch(/clear\s*agent\s*data/i)
        expect(template).not.toContain('clearAgentData')
        expect(script).not.toContain('clearAgentData')

        // (b) no code empties the agent data, and the texts of the action do not return under another name
        expect(script).not.toMatch(/\bagentData\s*=(?!=)/)
        expect(script).not.toMatch(/clear all agent data/i)
        expect(script).not.toMatch(/agent data has been deleted/i)
        expect(script).not.toMatch(/agent data is intact/i)

        // (c) the CircleX icon is imported only while the template uses it
        const tablerImport = script.split('\n').find((l) => l.includes("from '@vicons/tabler'")) || ''
        expect(tablerImport).not.toBe('')
        expect(/\bCircleX\b/.test(tablerImport)).toBe(template.includes('<CircleX'))

        // (d) the read-only display stays
        expect(count(template, 'title="Show Agent Data"')).toBe(1)
        expect(template).toMatch(/<n-icon[^>]*@click="showAgentDataModal = true"[^>]*title="Show Agent Data"/)
        expect(template).toContain('v-model:show="showAgentDataModal"')
        expect(template).toMatch(/<prism-editor[^>]*v-model="prettyAgentData"[^>]*:readonly="true"|<prism-editor[^>]*:readonly="true"[^>]*v-model="prettyAgentData"/)
    })

    it('T-1925 no source file of the UI offers the action or sends an agentData value', () => {
        const files = sourceFiles(SRC)
        const names = files.map((f) => relative(SRC, f))
        for (const expected of ['components/InstanceView.vue', 'components/InstancesOfOrg.vue', 'components/InstanceRevision.vue', 'store.ts', 'utils/graphqlQueries.ts']) {
            expect(names).toContain(expected)
        }
        const offenders = files
            .filter((f) => {
                const text = readFileSync(f, 'utf8')
                return /clear\s*agent\s*data/i.test(text) || /\bagentData\s*=(?!=)/.test(text) || /\bagentData\s*:/.test(text)
            })
            .map((f) => relative(SRC, f))
        expect(offenders).toEqual([])
        // the read selection of the instance documents stays
        expect(graphqlQueries.InstanceCoreGqlData).toMatch(/\bagentData\b/)
    })
})
