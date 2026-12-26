import { describe, expect, it } from 'vitest'
import { readFileSync, readdirSync } from 'fs'
import { join } from 'path'
import { fileURLToPath } from 'url'

// T-1417: every view that renders a repository property's synced-at shows the stale tag through isPropertySetStale.
const SRC = fileURLToPath(new URL('..', import.meta.url))
const vueFiles = (readdirSync(SRC, { recursive: true, encoding: 'utf8' }) as string[])
    .filter(f => f.endsWith('.vue'))
const rendering = vueFiles.filter(f => readFileSync(join(SRC, f), 'utf8').includes('syncedAt'))

describe('the stale tag wherever synced-at is shown (T-1417)', () => {
    it('T-1417 the properties table is among the files that render syncedAt', () => {
        expect(rendering.map(f => f.replace(/\\/g, '/'))).toContain('components/RepositoryPropertiesTable.vue')
    })

    for (const f of rendering) {
        it(`T-1417 ${f} calls isPropertySetStale and imports it from propertyStaleness`, () => {
            const text = readFileSync(join(SRC, f), 'utf8')
            expect(text).toContain('isPropertySetStale(')
            expect(text).toMatch(/import\s*\{[^}]*\bisPropertySetStale\b[^}]*\}\s*from\s*'[^']*propertyStaleness'/)
        })
    }
})
