import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'
import { withNoRecipientsTag } from './outputEventRecipients'

describe('an email action without recipients', () => {
    it.each([[[]], [null]])('is marked (%j)', (users) => {
        const cell: any = withNoRecipientsTag('Email Notification', { type: 'EMAIL_NOTIFICATION', users })
        expect(cell.children[0]).toBe('Email Notification')
        expect(cell.children[2].props).toMatchObject({
            type: 'warning', 'data-testid': 'no-recipients-tag', title: 'This action has no recipients, so nobody gets this email.',
        })
    })

    it('has no tag when it has recipients, when they were not read, and for other types', () => {
        expect(withNoRecipientsTag('Email', { type: 'EMAIL_NOTIFICATION', users: ['user-1'] })).toBe('Email')
        expect(withNoRecipientsTag('Email', { type: 'EMAIL_NOTIFICATION' })).toBe('Email')
        expect(withNoRecipientsTag('Lock', { type: 'LOCK', users: [] })).toBe('Lock')
    })

    it('the component page reads the recipients of the policy that an organization rule assigns', () => {
        const store = readFileSync(fileURLToPath(new URL('../store.ts', import.meta.url)), 'utf8')
        const lists = [...store.matchAll(/globalOutputEvents \{([^}]*)\}/g)].map(m => m[1].trim().split(/\s+/))
        expect(lists).toHaveLength(1)
        expect(lists[0]).toContain('users')
    })
})
