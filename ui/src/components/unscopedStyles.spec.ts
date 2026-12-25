// A <style> block without `scoped` applies to the whole application, also to a component that happens to use the same class
// name for something else. Unit tests do not load these styles, so nothing else here would notice.
import { readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { parse } from '@vue/compiler-sfc'
import { compileString } from 'sass'
import { expect, it } from 'vitest'

const SRC = join(__dirname, '..')
/** Its unscoped block is where the styles are that every component may use. */
const SHARED = 'App.vue'
/** Components that share a style of another one on purpose: 'component | class | where the style is'. */
const INTENDED = [
    'components/SystemSettings.vue | nameBlock | components/UserProfile.vue',
    'components/UserProfile.vue | nameBlock | components/SystemSettings.vue',
    'components/task/TaskTitle.vue | tag--history | components/AiAgentBoardsPanel.vue'
]

/** The class names a template gives: static ones, and those written out in a :class binding. */
function classesOf (node: any, found = new Set<string>()): Set<string> {
    const add = (names: string) => names.split(/\s+/).filter(Boolean).forEach(n => found.add(n))
    for (const p of node.props ?? []) {
        if (p.name === 'class') add(p.value?.content ?? '')
        if (p.name === 'bind' && p.arg?.content === 'class') {
            for (const m of (p.exp?.content ?? '').matchAll(/['"`]([\w -]+)['"`]|[{,]\s*([\w-]+)\s*:/g)) add(m[1] ?? m[2])
        }
    }
    for (const child of node.children ?? []) classesOf(child, found)
    return found
}

/** The classes named by each selector of the unscoped blocks. */
function unscopedSelectors (styles: { content: string, scoped?: boolean }[]): string[][] {
    return styles.filter(s => !s.scoped).flatMap(s => {
        const css = compileString(s.content).css.replace(/\/\*[\s\S]*?\*\//g, '')
        return [...css.matchAll(/([^{}]+)\{/g)].flatMap(rule => rule[1].split(','))
            .map(selector => [...selector.matchAll(/\.([a-zA-Z][\w-]*)/g)].map(m => m[1]))
    })
}

it('no component uses a class that an unscoped style of another component changes', () => {
    const components = (readdirSync(SRC, { recursive: true }) as string[]).filter(f => f.endsWith('.vue')).map(file => {
        const { template, styles } = parse(readFileSync(join(SRC, file), 'utf8')).descriptor
        return { file, classes: template?.ast ? classesOf(template.ast) : new Set<string>(), selectors: unscopedSelectors(styles) }
    })
    const hits = new Set<string>()
    for (const { file, classes } of components) {
        for (const other of components.filter(c => c.file !== file && c.file !== SHARED)) {
            for (const selector of other.selectors) {
                // a selector that also names a class from elsewhere, as '.boardsPanel .hint' does, does not reach this component
                if (selector.length && selector.every(c => classes.has(c))) hits.add(`${file} | ${selector[0]} | ${other.file}`)
            }
        }
    }
    expect([...hits].sort()).toEqual(INTENDED)
})
