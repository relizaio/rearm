import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { PARAGRAPHS, joinParagraphs } from './confirmation'

describe('a confirmation of several paragraphs', () => {
    it('leaves out what does not apply', () => {
        expect(joinParagraphs('a', '', false, undefined, 'b')).toBe('a\n\nb')
    })
    // the dialog is drawn outside of every component, so the class has to be in the unscoped style of the application
    it('has a style that shows the paragraphs', () => {
        const app = readFileSync(fileURLToPath(new URL('../App.vue', import.meta.url)), 'utf8')
        expect(app).toMatch(new RegExp(`\\.${PARAGRAPHS.htmlContainer} \\{[^}]*white-space: pre-line`))
    })
})
