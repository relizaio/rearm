import { describe, expect, it } from 'vitest'
import { isBlankNamespace, namespaceOrDefault } from '@/utils/blankNamespace'

describe('blank product namespace reads as default', () => {
    it('T-5530 a blank reads default, any other text is returned as given', () => {
        expect(namespaceOrDefault(null)).toBe('default')
        expect(namespaceOrDefault(undefined)).toBe('default')
        expect(namespaceOrDefault('')).toBe('default')
        expect(namespaceOrDefault('  \t ')).toBe('default')
        expect(namespaceOrDefault('team-a')).toBe('team-a')
        expect(namespaceOrDefault(' team-a ')).toBe(' team-a ')
        expect(isBlankNamespace(' team-a ')).toBe(false)
        expect(isBlankNamespace('\n')).toBe(true)
    })
})
