import { describe, expect, it } from 'vitest'
import { countNoun } from './countNoun'

describe('countNoun (FDAW-403)', () => {
    it('keeps zero and more than one plural, and one singular', () => {
        expect(countNoun(0, 'finding')).toBe('0 findings')
        expect(countNoun(1, 'finding')).toBe('1 finding')
        expect(countNoun(2, 'finding')).toBe('2 findings')
        expect(countNoun(1, 'support change')).toBe('1 support change')
        expect(countNoun(3, 'support change')).toBe('3 support changes')
    })
    it('takes an irregular plural', () => {
        expect(countNoun(1, 'box', 'boxes')).toBe('1 box')
        expect(countNoun(2, 'box', 'boxes')).toBe('2 boxes')
    })
})
