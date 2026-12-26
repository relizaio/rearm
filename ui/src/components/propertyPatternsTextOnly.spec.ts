import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * T-724: property keys and values reach the page as text only. The new files hold no HTML sink, no link built from a
 * value and no sweetalert2 dialog. The three edited views hold no HTML sink, and inside every Swal.fire({...}) literal
 * the keys sweetalert2 renders as HTML (html, title, footer) keep their counts from before this change. A later
 * legitimate change to those counts updates the expected numbers here, with its reason.
 */
const read = (path: string): string => readFileSync(fileURLToPath(new URL(path, import.meta.url)), 'utf8')
const stripComments = (src: string): string => src
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:\\])\/\/.*$/gm, '$1')
const count = (text: string, needle: string): number => text.split(needle).length - 1

/** The text of each Swal.fire({...}) object literal, braces matched. */
function swalLiterals (src: string): string[] {
    const out: string[] = []
    let at = src.indexOf('Swal.fire(')
    while (at >= 0) {
        const open = src.indexOf('{', at)
        let depth = 0
        let end = open
        for (; end < src.length; end++) {
            if (src[end] === '{') depth++
            else if (src[end] === '}') { depth--; if (depth === 0) break }
        }
        out.push(src.slice(open, end + 1))
        at = src.indexOf('Swal.fire(', end)
    }
    return out
}
const keyCount = (literals: string[], key: string): number =>
    literals.reduce((n, l) => n + (l.match(new RegExp(`(^|[^A-Za-z0-9_$])${key}\\s*:`, 'g')) || []).length, 0)

const NEW_FILES = ['./PropertyPatternDrawer.vue', './PropertyPatternPreview.vue', './RepositoryPropertiesTable.vue', '../utils/propertyPatterns.ts']
const NEW_FILE_BANNED = ['v-html', 'innerHTML', 'outerHTML', 'insertAdjacentHTML', 'html:', ':href', 'href:', 'linkify', 'Swal.fire']
const VIEW_SINKS = ['v-html', 'innerHTML', 'outerHTML', 'insertAdjacentHTML', 'linkify']
const VIEW_SWAL_KEYS: Array<[string, number, number, number]> = [
    ['./BranchView.vue', 0, 0, 0],
    ['./VcsRepository.vue', 0, 0, 0],
    // html: newKeyMessage is the API-key message; the four title: values are string literals.
    ['./ComponentView.vue', 1, 4, 0]
]

describe('T-724 property text is rendered as text only', () => {
    for (const file of NEW_FILES) {
        it(`${file} holds no HTML sink, link or dialog`, () => {
            const src = stripComments(read(file))
            expect(src.length).toBeGreaterThan(0)
            for (const banned of NEW_FILE_BANNED) expect({ banned, n: count(src, banned) }).toEqual({ banned, n: 0 })
        })
    }

    for (const [file, html, title, footer] of VIEW_SWAL_KEYS) {
        it(`${file} holds no HTML sink and keeps its Swal html/title/footer counts`, () => {
            const src = stripComments(read(file))
            for (const sink of VIEW_SINKS) expect({ sink, n: count(src, sink) }).toEqual({ sink, n: 0 })
            const literals = swalLiterals(src)
            expect({ html: keyCount(literals, 'html'), title: keyCount(literals, 'title'), footer: keyCount(literals, 'footer') })
                .toEqual({ html, title, footer })
        })
    }
})
