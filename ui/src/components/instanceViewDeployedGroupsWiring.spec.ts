import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { parse as parseSfc } from '@vue/compiler-sfc'

/**
 * Wiring guard for the three groups of the Deployed tab of the instance view (TPF-327). InstanceView
 * is never mounted in tests, so this reads its source (comments stripped), the
 * instanceViewPostureWiring.spec.ts idiom; the rules run in utils/instanceDeployedGroups.spec.ts.
 * Every cut is first shown to be non-empty and to hold a known positive, so a cut that found
 * nothing cannot pass a negative.
 */
const source = readFileSync(fileURLToPath(new URL('./InstanceView.vue', import.meta.url)), 'utf8')
const descriptor = parseSfc(source).descriptor
const script = (descriptor.scriptSetup || descriptor.script)!.content
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/.*$/gm, '$1')
const template = descriptor.template!.content.replace(/<!--[\s\S]*?-->/g, '')

const TABLE_TAG = /<n-data-table[\s>/]/g
const NONE_LINE = '{{ noneText(selectedNamespace) }}'
const DETAILS_KNOWN = 'v-if="!deployedDetailsLoading && !deployedDetailsFailed"'

function count (haystack: string, needle: string | RegExp): number {
    return typeof needle === 'string'
        ? haystack.split(needle).length - 1
        : (haystack.match(new RegExp(needle.source, 'g')) || []).length
}

/** The whole `<tag ...>...</tag>` element of `text` whose opening tag starts at `start`, nested tags of the same name counted. */
function elementFrom (text: string, start: number, tag: string): string {
    if (start < 0 || !text.startsWith(`<${tag}`, start)) return ''
    const tags = new RegExp(`<${tag}[\\s>]|</${tag}>`, 'g')
    tags.lastIndex = start
    let depth = 0
    for (let m = tags.exec(text); m; m = tags.exec(text)) {
        depth += m[0] === `</${tag}>` ? -1 : 1
        if (depth === 0) return text.slice(start, m.index + m[0].length)
    }
    return ''
}

/** The opening tag of the element of `text` that holds the text at `at`. */
function openingTagBefore (text: string, at: number): string {
    const start = text.lastIndexOf('<', at)
    return start < 0 ? '' : text.slice(start, text.indexOf('>', start) + 1)
}

/** The opening tag starting at `start`. */
function openingTagAt (text: string, start: number): string {
    return start < 0 ? '' : text.slice(start, text.indexOf('>', start) + 1)
}

const deployedPanel = elementFrom(template, template.indexOf(`<div v-if="activeTab === 'deployed-releases'`), 'div')

/** The group blocks of the Deployed panel, in order. */
function blocks (): string[] {
    return [...deployedPanel.matchAll(/<div class="instanceReleaseBlock /g)]
        .map((m) => elementFrom(deployedPanel, m.index!, 'div'))
}

function block (className: string): string {
    return blocks().find((b) => openingTagAt(b, 0).includes(className)) || ''
}

/** The statement `const <name> = computed(...)`, up to the end of its line. */
function computedLine (name: string): string {
    return script.split('\n').find((line) => line.startsWith(`const ${name} `)) || ''
}

/** The text of `const <name> = function (...) { ... }`, by the closing brace at the start of a line. */
function functionBody (name: string): string {
    return script.match(new RegExp(`const ${name} = function[\\s\\S]*?\\n\\}`))?.[0] || ''
}

describe('InstanceView draws three groups on the Deployed tab (TPF-327)', () => {
    it('T-3117 the three titles in order, three tables, each on its group', () => {
        expect(deployedPanel).toContain('Deployed Component Releases:')
        const titles = ['Deployed Component Releases:', 'Deployed Outside Requested Products:', 'Unmatched Deployed Images:']
        const at = titles.map((title) => deployedPanel.indexOf(title))
        for (let i = 0; i < titles.length; i++) {
            expect(at[i], titles[i]).toBeGreaterThan(0)
            expect(count(deployedPanel, titles[i]), titles[i]).toBe(1)
        }
        expect(at[0]).toBeLessThan(at[1])
        expect(at[1]).toBeLessThan(at[2])

        expect(count(deployedPanel, TABLE_TAG)).toBe(3)
        const tables = [...deployedPanel.matchAll(TABLE_TAG)].map((m) => openingTagAt(deployedPanel, m.index!))
        const data = tables.map((tag) => tag.match(/:data="([^"]+)"/)?.[1])
        expect(data).toEqual([
            'deployedTab.componentReleases.rows',
            'deployedTab.outsideRequestedProducts.rows',
            'deployedTab.unmatchedImages.rows'
        ])
        for (const binding of data) expect(count(template, `:data="${binding}"`), binding).toBe(1)

        expect(count(template, ':columns="deployedReleaseFeilds"')).toBe(2)
        expect(count(deployedPanel, ':columns="deployedReleaseFeilds"')).toBe(2)
        expect(count(template, ':columns="unmatchedImageFields"')).toBe(1)
        expect(tables[0]).toContain(':columns="deployedReleaseFeilds"')
        expect(tables[1]).toContain(':columns="deployedReleaseFeilds"')
        expect(tables[2]).toContain(':columns="unmatchedImageFields"')

        expect(block('actualReleasesOnInstance')).toContain('Deployed Component Releases:')
        expect(block('outsideRequestedProductsOnInstance')).toContain('Deployed Outside Requested Products:')
        expect(block('unmatchedImagesOnInstance')).toContain('Unmatched Deployed Images:')
    })

    it('T-3117 one column definition shared, and the script names no mark', () => {
        expect(count(script, 'const deployedReleaseFeilds')).toBe(1)
        expect(count(script, "key: 'deliverable'")).toBe(2)
        for (const mark of ['OUTSIDE_REQUESTED_PRODUCTS', 'COMPONENT_RELEASES', '.group ===', '.group !==', 'DeployedReleaseGroup']) {
            expect(script, mark).not.toContain(mark)
        }
        const parse = functionBody('parseDeployedReleases')
        expect(parse).toContain('originalReleaseId')
        expect(parse).toContain('group: rl.group')

        const tab = computedLine('deployedTab')
        expect(tab).toMatch(/computed\(/)
        expect(tab).toContain('deployedTabView(allDeployedRows.value, allUnmatchedRows.value, selectedNamespace.value)')

        expect(template).not.toContain(':data="deployedReleases"')
        expect(template).not.toMatch(/\bdeployedReleases\b/)
        expect(template).not.toContain('filteredUnmatchedReleases')
        expect(script).not.toMatch(/\bconst deployedReleases\b/)
        expect(script).not.toContain('filteredUnmatchedReleases')
    })

    it('T-3118 an empty group shows its title and one none line; no group is hidden', () => {
        const all = blocks()
        expect(all.length).toBe(3)
        expect(count(deployedPanel, NONE_LINE)).toBe(3)
        for (const b of all) {
            expect(b).not.toBe('')
            expect(count(b, NONE_LINE)).toBe(1)
            const opening = openingTagAt(b, 0)
            expect(opening).toContain('instanceReleaseBlock')
            expect(opening).not.toMatch(/\bv-(if|else-if|else|show)\b/)
        }
    })

    it('T-3118 the outside group: the note always, the not determined line, and nothing before the details are known', () => {
        const outside = block('outsideRequestedProductsOnInstance')
        expect(outside).toContain('Deployed Outside Requested Products:')

        expect(count(outside, '{{ OUTSIDE_GROUP_NOTE }}')).toBe(1)
        const noteAt = outside.indexOf('{{ OUTSIDE_GROUP_NOTE }}')
        const noteTag = openingTagBefore(outside, noteAt)
        expect(noteTag).toContain('groupNote')
        expect(noteTag).not.toMatch(/\bv-(if|else-if|else|show)\b/)

        const known = elementFrom(outside, outside.indexOf(`<template ${DETAILS_KNOWN}`), 'template')
        expect(known).not.toBe('')
        expect(known).not.toContain('OUTSIDE_GROUP_NOTE')
        expect(count(outside, '{{ GROUP_NOT_DETERMINED_TEXT }}')).toBe(1)
        expect(known).toContain('{{ GROUP_NOT_DETERMINED_TEXT }}')
        expect(openingTagBefore(known, known.indexOf('{{ GROUP_NOT_DETERMINED_TEXT }}'))).toContain('v-if="!deployedTab.determined"')
        expect(count(known, TABLE_TAG)).toBe(1)
        expect(known).toContain(':data="deployedTab.outsideRequestedProducts.rows"')
        expect(known).toContain(NONE_LINE)
        expect(openingTagBefore(known, known.indexOf(NONE_LINE))).toContain('v-else-if="deployedTab.determined"')
        expect(count(outside, TABLE_TAG)).toBe(1)

        const countSpan = openingTagBefore(outside, outside.indexOf('deployedTab.outsideRequestedProducts.total'))
        expect(countSpan).toContain('data-testid="instance-count-outside"')
        expect(countSpan).toContain(DETAILS_KNOWN)
    })

    it('T-3118 the first group keeps its loading and failure lines; the unmatched none line is the v-else of its table', () => {
        const first = block('actualReleasesOnInstance')
        expect(first).toContain('v-if="deployedDetailsLoading"')
        expect(first).toContain('v-else-if="deployedDetailsFailed"')
        expect(first).toContain('Could not load deployed release details.')
        const firstTable = openingTagAt(first, first.search(TABLE_TAG))
        expect(firstTable).toContain('v-else-if="deployedTab.componentReleases.rows.length"')
        expect(openingTagBefore(first, first.indexOf(NONE_LINE))).toMatch(/^<div v-else\b/)

        const unmatched = block('unmatchedImagesOnInstance')
        expect(unmatched).toContain('Unmatched Deployed Images:')
        expect(count(unmatched, TABLE_TAG)).toBe(1)
        const tableAt = unmatched.search(TABLE_TAG)
        const table = openingTagAt(unmatched, tableAt)
        expect(table).toContain('v-if="deployedTab.unmatchedImages.rows.length"')
        const afterTable = unmatched.slice(tableAt + table.length).trimStart()
        expect(afterTable.startsWith('<div v-else')).toBe(true)
        expect(openingTagBefore(afterTable, afterTable.indexOf(NONE_LINE))).toBe(openingTagAt(afterTable, 0))
        expect(unmatched).not.toContain('deployedDetailsLoading')
    })
})
