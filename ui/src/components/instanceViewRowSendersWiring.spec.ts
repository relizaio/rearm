import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Wiring guard for the Sender column of the deployed release rows and the unmatched images of the
 * instance view (TPF-328). InstanceView is never mounted in tests, so this reads its source (comments
 * stripped), the instanceViewPostureWiring.spec.ts idiom; the behaviour runs in
 * utils/instanceRowSenders.spec.ts.
 */
const source = readFileSync(fileURLToPath(new URL('./InstanceView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')

const template = descriptor.template!.content.replace(/<!--[\s\S]*?-->/g, '')
const styles = descriptor.styles.map((block) => block.content).join('\n').replace(/\/\*[\s\S]*?\*\//g, '')

/** The element that opens at `start` of a template (this view's by default), up to its matching closing `</div>`. */
function divAt (start: number, text: string = template): string {
    const tags = /<div\b|<\/div>/g
    tags.lastIndex = start
    let depth = 0
    for (let tag = tags.exec(text); tag; tag = tags.exec(text)) {
        depth += tag[0] === '</div>' ? -1 : 1
        if (depth === 0) return text.slice(start, tag.index + tag[0].length)
    }
    return ''
}

/** The declarations of the style rule whose selector is exactly `selector`, in this view's styles by default. */
function styleBlock (selector: string, text: string = styles): string {
    const at = text.indexOf(selector + ' {')
    if (at < 0) return ''
    return text.slice(text.indexOf('{', at) + 1, text.indexOf('}', at))
}

function count (haystack: string, needle: string): number {
    return haystack.split(needle).length - 1
}

/** A top-level function, `function <name>(...)` or `const <name> = function (...)`, up to its closing brace. */
function fn (name: string): string {
    return script.match(new RegExp(`(function ${name}|const ${name} = (async )?function)\\s*\\([^)]*\\)[^{]*\\{[\\s\\S]*?\\n\\}`))?.[0] || ''
}

/** The text of a top-level array literal `const <name>: any[] = [ ... ]`. */
function arrayLiteral (name: string): string {
    return script.match(new RegExp(`const ${name}: any\\[\\] = \\[[\\s\\S]*?\\n\\]`))?.[0] || ''
}

describe('InstanceView names the sender of each deployed row and unmatched image (TPF-328)', () => {
    it('T-3123 one Sender column, pushed to the deployed releases and the unmatched images only', () => {
        const start = script.indexOf('const rowSendersColumn = {')
        expect(start).toBeGreaterThan(-1)
        const definition = script.slice(start, script.indexOf('\n}', start) + 2)
        expect(definition).toContain("key: 'senders'")
        expect(definition).toContain("title: 'Sender'")
        expect(definition).toContain('renderRowSenders(rowSenderCell(row.senders, updatedInstance.value?.senders')

        expect(count(script, 'deployedReleaseFeilds.push(rowSendersColumn)')).toBe(1)
        expect(count(script, 'unmatchedImageFields.push(rowSendersColumn)')).toBe(1)
        // one definition and two pushes: no other table carries the column
        expect(count(script, 'rowSendersColumn')).toBe(3)
        for (const array of ['targetReleaseFeilds', 'matchedProductFields', 'deploymentFailureFields', 'deployedReleaseFeilds', 'unmatchedImageFields']) {
            const text = arrayLiteral(array)
            expect(text, array).toContain('key: ')
            expect(text, array).not.toContain('rowSendersColumn')
            expect(text, array).not.toContain('renderRowSenders')
        }

        const imports = script.split('\n').find((l) => l.includes("from '@/utils/instanceRowSenders'")) || ''
        expect(imports).toMatch(/\brenderRowSenders\b/)
        expect(imports).toMatch(/\browSenderCell\b/)
    })

    it('T-3123 the deployed rows carry their senders, and the view keeps no copy of the formatting', () => {
        const parse = fn('parseDeployedReleases')
        expect(parse).toContain('namespace: rl.namespace')
        expect(parse).toContain('senders: rl.senders')
        expect(script).not.toContain("'report received'")
        expect(script).not.toContain("'stored data'")
    })

    it('T-3125 the tables of the Deployed tab keep the words of every column and leave the plain auto layout alone', () => {
        // (a) the panel carries the class the style rule is keyed on
        const panelStart = template.indexOf('<div v-if="activeTab === \'deployed-releases\'')
        expect(panelStart).toBeGreaterThan(-1)
        const panel = divAt(panelStart)
        expect(panel).toContain('Deployed Component Releases:')
        const openingTag = panel.slice(0, panel.indexOf('>') + 1)
        expect(openingTag).toContain('class="deployedTabTables"')
        expect(count(template, 'deployedTabTables')).toBe(1)

        // (b) one scoped rule for the headers and one for the cells of the tables under the panel
        const th = styleBlock('.deployedTabTables :deep(.n-data-table-th)')
        expect(th).toContain('white-space: nowrap')
        const td = styleBlock('.deployedTabTables :deep(.n-data-table-td)')
        expect(td).toContain('word-break: normal')
        expect(td).toContain('overflow-wrap: normal')

        // (c) every table over the two column arrays is inside the panel, in plain auto layout
        const panelEnd = panelStart + panel.length
        const tableTags = /<n-data-table(\s+[^\s=>/]+(="[^"]*")?)*\s*\/?>/g
        let carrying = 0
        for (let tag = tableTags.exec(template); tag; tag = tableTags.exec(template)) {
            if (!/:columns="(deployedReleaseFeilds|unmatchedImageFields)"/.test(tag[0])) continue
            carrying++
            expect(tag.index, tag[0]).toBeGreaterThan(panelStart)
            expect(tag.index + tag[0].length, tag[0]).toBeLessThanOrEqual(panelEnd)
            for (const option of ['scroll-x', 'table-layout', 'max-height', 'flex-height', 'virtual-scroll']) {
                expect(tag[0], option).not.toContain(option)
            }
        }
        expect(carrying).toBeGreaterThanOrEqual(2)

        // (d) the column and the two arrays set no width and no ellipsis
        const start = script.indexOf('const rowSendersColumn = {')
        expect(start).toBeGreaterThan(-1)
        const definition = script.slice(start, script.indexOf('\n}', start) + 2)
        expect(definition).toContain("key: 'senders'")
        for (const option of ['width', 'minWidth', 'maxWidth', 'ellipsis', 'fixed', 'resizable']) {
            expect(definition, option).not.toContain(option)
        }
        for (const array of ['deployedReleaseFeilds', 'unmatchedImageFields']) {
            const text = arrayLiteral(array)
            expect(text, array).toContain('key: ')
            expect(text, array).not.toContain('ellipsis')
        }
    })
})

/*
 * The page that hosts the view: its frame is the item of the flexible column of a grid, and must be
 * held to that column, or a table of the view that keeps its words whole widens the whole view past
 * the window instead of scrolling in its own block (TPF-328, F-3).
 */
const hostDescriptor = parseSfc(readFileSync(fileURLToPath(new URL('./InstancesOfOrg.vue', import.meta.url)), 'utf8')).descriptor
const hostTemplate = hostDescriptor.template!.content.replace(/<!--[\s\S]*?-->/g, '')
const hostStyles = hostDescriptor.styles.map((block) => block.content).join('\n').replace(/\/\*[\s\S]*?\*\//g, '')

describe('the instance page holds the frame of the view to its grid column (TPF-328)', () => {
    it('T-3126 the frame of the view is the grid item, and its rule sets min-width: 0 in a scoped block', () => {
        // (a) the frame holds the view, and the frame is an item of the grid
        expect(count(hostTemplate, 'class="instanceDetails"')).toBe(1)
        const frameStart = hostTemplate.indexOf('<div class="instanceDetails"')
        expect(frameStart).toBeGreaterThan(-1)
        const frame = divAt(frameStart, hostTemplate)
        expect(frame).toContain('<instance-view')
        expect(count(hostTemplate, '<div class="instanceDisplayWrapper">')).toBe(1)
        const gridStart = hostTemplate.indexOf('<div class="instanceDisplayWrapper">')
        const grid = divAt(gridStart, hostTemplate)
        expect(grid).not.toBe('')
        expect(frameStart).toBeGreaterThan(gridStart)
        expect(frameStart + frame.length).toBeLessThanOrEqual(gridStart + grid.length)

        // (b) every style block is scoped; the grid is a grid, and its item may be narrower than its content
        expect(hostDescriptor.styles.length).toBeGreaterThan(0)
        for (const block of hostDescriptor.styles) expect(block.scoped).toBe(true)
        expect(styleBlock('.instanceDisplayWrapper', hostStyles)).toContain('display: grid')
        expect(styleBlock('.instanceDetails', hostStyles)).toContain('min-width: 0')
        expect(count(hostStyles, 'min-width: 0')).toBe(1)
    })
})
