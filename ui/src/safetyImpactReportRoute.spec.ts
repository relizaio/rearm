// @vitest-environment happy-dom
//
// SAFE-77 u5 (SAFE-73 architecture 3.6; REQ-7314): the app router resolves the Safety impact report page with the
// release uuid and the org of ?org= ('' when absent).
import { describe, expect, it, vi } from 'vitest'

vi.mock('@/components/AppHome.vue', () => ({ default: { name: 'AppHome', render: () => null } }))
vi.mock('@/components/UserProfile.vue', () => ({ default: { name: 'UserProfile', render: () => null } }))

const { default: RouterModule } = await import('./router')
const router = RouterModule.Router

const REL = 'aaaaaaaa-0000-4000-8000-000000000001'
const ORG = '11111111-2222-4333-8444-555555555555'

function propsOf (path: string) {
    const r = router.resolve(path)
    expect(r.name).toBe('SafetyImpactReport')
    const p: any = r.matched[0].props.default
    return typeof p === 'function' ? p(r) : p
}

describe('SAFE-77 u5 route', () => {
    it('resolves with the release uuid prop and orgUuid from ?org=', () => {
        expect(propsOf(`/release/${REL}/safetyImpactReport?org=${ORG}`)).toEqual({ releaseUuid: REL, orgUuid: ORG })
    })

    it('orgUuid is empty without ?org=', () => {
        expect(propsOf(`/release/${REL}/safetyImpactReport`)).toEqual({ releaseUuid: REL, orgUuid: '' })
    })

    it('the named route builds the path', () => {
        expect(router.resolve({ name: 'SafetyImpactReport', params: { releaseUuid: REL }, query: { org: ORG } }).fullPath)
            .toBe(`/release/${REL}/safetyImpactReport?org=${ORG}`)
    })
})
