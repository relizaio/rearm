// FDAW-240 C-4 (FDAW-239 Finding 3, FDAW-172 T-1): no n-space on the Regulatory tab's draft card or submissions panel
// has a child that comes and goes (v-if, v-else-if, v-else). NSpace re-parents each child into an item wrapper with
// one shared key, so such a child left stale or misplaced buttons and fields until a remount. Source-level guard.
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { parse } from 'vue/compiler-sfc'

const FILES = ['SubmissionDraftCard.vue', 'ReleaseSubmissionsPanel.vue']
const CONDITIONAL = ['if', 'else-if', 'else']
const ELEMENT = 1
const DIRECTIVE = 7

/** Each n-space child with a v-if, v-else-if or v-else, as "file:line <tag v-...>". */
function conditionalSpaceItems (source: string, file: string): string[] {
    const { descriptor, errors } = parse(source, { filename: file })
    expect(errors, file).toEqual([])
    const found: string[] = []
    const walk = (node: any) => {
        if (node.type !== ELEMENT) return
        const isSpace = node.tag === 'n-space' || node.tag === 'NSpace'
        for (const child of node.children ?? []) {
            if (isSpace && child.type === ELEMENT) {
                const dir = (child.props ?? []).find((p: any) => p.type === DIRECTIVE && CONDITIONAL.includes(p.name))
                if (dir) found.push(file + ':' + child.loc.start.line + ' <' + child.tag + ' v-' + dir.name + '>')
            }
            walk(child)
        }
    }
    for (const child of descriptor.template?.ast?.children ?? []) walk(child)
    return found
}

describe('the Regulatory rows keep no conditional child in n-space (FDAW-240 C-4)', () => {
    it.each(FILES)('%s', (file) => {
        const source = readFileSync(resolve(__dirname, file), 'utf8')
        expect(conditionalSpaceItems(source, file)).toEqual([])
    })

    it('control: the guard finds both conditional children of an inline n-space, with their lines', () => {
        const sfc = '<template>\n<div>\n<n-space><a v-if="x"/><b v-if="y"/></n-space>\n'
            + '<NSpace>\n<template v-if="z"><i/></template>\n<u v-else/>\n</NSpace>\n<n-space><c/></n-space>\n</div>\n</template>\n'
        expect(conditionalSpaceItems(sfc, 'Inline.vue')).toEqual(['Inline.vue:3 <a v-if>', 'Inline.vue:3 <b v-if>',
            'Inline.vue:5 <template v-if>', 'Inline.vue:6 <u v-else>'])
    })
})
