// @vitest-environment happy-dom
//
// The signing keys of an owner: what the question at Revoke and the tooltip say about a key that
// is enrolled more than once.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

const dispatch = vi.fn()
vi.mock('vuex', () => ({ useStore: () => ({ dispatch }) }))
vi.mock('naive-ui', async (original) => ({
    ...await original<typeof import('naive-ui')>(),
    useNotification: () => ({ success: vi.fn(), error: vi.fn() }),
}))

const { default: SigningKeyManager } = await import('./SigningKeyManager.vue')

const FULL = '0123456789ABCDEF01234567FEDCBA9876543210'
const ID = 'FEDCBA9876543210'
const QUESTION = 'Revoke this enrolment? Commits checked from now on are no longer verified with it. Verdicts that exist stay.'

const key = (uuid: string, fingerprint: string, more: any = {}) => ({
    uuid, format: 'GPG', fingerprint, pubKey: `text of ${uuid}`, identity: null, createdDate: '2026-12-01T10:00:00Z', revokedAt: null, ...more,
})

let wrapper: VueWrapper<any>
async function mountWith (keys: any[]) {
    dispatch.mockImplementation(async (action: string) => action === 'fetchSigningKeysOfOwner' ? keys : null)
    wrapper = mount(SigningKeyManager, { props: { org: 'o1', ownerType: 'COMMITTER', ownerUuid: 'c1' }, attachTo: document.body })
    await flushPromises()
}

async function question (row: number): Promise<string> {
    const buttons = wrapper.findAll('button').filter(b => b.text() === 'Revoke')
    await buttons[row].trigger('click')
    await vi.waitFor(() => expect(document.body.textContent).toContain('Revoke this enrolment?'))
    return document.querySelector('.n-popconfirm__body')!.textContent!.trim()
}

beforeEach(() => dispatch.mockReset())
afterEach(() => {
    wrapper.unmount()
    document.body.innerHTML = ''
})

describe('SigningKeyManager', () => {
    it('asks about the one enrolment when the key has no other', async () => {
        await mountWith([key('a', FULL), key('b', '1111222233334444'), key('c', ID, { revokedAt: '2026-12-02T10:00:00Z' })])
        expect(await question(0)).toBe(QUESTION)
    })

    it('names the other active enrolments of the key', async () => {
        const spelled = FULL.toLowerCase()
        await mountWith([key('a', ID), key('b', FULL), key('c', spelled)])
        expect(await question(0)).toBe(
            `${QUESTION} This key is enrolled more than once. To stop it, also revoke: ${FULL}, ${spelled}.`)
    })

    it('revokes the one enrolment only', async () => {
        await mountWith([key('a', ID), key('b', FULL)])
        await question(0)
        const confirm = [...document.querySelectorAll<HTMLButtonElement>('.n-popconfirm__action button')].at(-1)!
        confirm.click()
        await flushPromises()
        expect(dispatch.mock.calls.filter(c => c[0] === 'revokeSigningKey')).toEqual([['revokeSigningKey', 'a']])
    })

    it('says in the tooltip until when a key counts', async () => {
        await mountWith([])
        await wrapper.find('.info-icon').trigger('mouseenter')
        await vi.waitFor(() => expect(document.body.textContent!.replace(/\s+/g, ' ')).toContain(
            'A revoked key is not used for new checks; verdicts that exist stay. '
            + 'A key that is enrolled more than once counts until every enrolment of it is revoked.'))
    })
})
