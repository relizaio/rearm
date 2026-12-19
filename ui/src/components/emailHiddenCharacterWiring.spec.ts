import { describe, it, expect } from 'vitest'
import { readFileSync } from 'fs'
import { fileURLToPath } from 'url'

/**
 * FDAW-360 architecture-3.md 4.7: how the four forms and the address displays use utils/emailAddresses. The
 * components are never mounted in tests, so their source is read (the orgSettingsUsersSearchWiring.spec.ts pattern).
 */
const read = (name: string): string => readFileSync(fileURLToPath(new URL(`./${name}`, import.meta.url)), 'utf8')
const orgSettings = read('OrgSettings.vue')
const orgIntegrations = read('OrgIntegrations.vue')
const signUpFlow = read('SignUpFlow.vue')
const distribution = read('DistributionOfOrg.vue')

/** The source text of a top-level function, from its header to the next top-level `}` line. */
function body (source: string, header: RegExp): string {
    const m = header.exec(source)
    expect(m, String(header)).not.toBeNull()
    const start = m!.index
    const end = source.indexOf('\n}\n', start)
    return source.slice(start, end + 3)
}

const IMPORT = (names: string): RegExp => new RegExp(`import \\{ ${names} \\} from '@/utils/emailAddresses'`)

describe('FDAW-360 e-mail hidden character wiring', () => {
    // 4.7 case 29
    it('OrgSettings pre-checks the invite and renders addresses through visibleAddress', () => {
        expect(orgSettings).toMatch(IMPORT('hiddenCharacterTextAnyLength, visibleAddress'))
        const invite = body(orgSettings, /async function inviteUser\(\) \{/)
        const check = invite.indexOf('hiddenCharacterTextAnyLength(invitee.value.email)')
        expect(check).toBeGreaterThan(-1)
        expect(check).toBeLessThan(invite.indexOf('graphqlClient.mutate'))
        const userColumn = orgSettings.slice(orgSettings.indexOf('const userEmailColumn ='), orgSettings.indexOf('const userEmailColumnReactive'))
        expect(userColumn).toContain('visibleAddress(row.email)')
        const inactive = orgSettings.slice(orgSettings.indexOf('const inactiveUserFields = ['))
        expect(inactive.slice(0, inactive.indexOf("key: 'name'"))).toContain('render: (row: any) => visibleAddress(row.email)')
        const invitees = orgSettings.slice(orgSettings.indexOf('const inviteeFields = ['))
        expect(invitees.slice(0, invitees.indexOf("key: 'type'"))).toContain('render: (row: any) => visibleAddress(row.email)')
        expect(orgSettings).toContain('User Permissions for {{ visibleAddress(selectedUser.email) }}')
        expect(orgSettings).toContain('`Combined Permissions for the User ${visibleAddress(row.email)}:')
        expect(orgSettings).toMatch(/cancelInvite\(row\.email\)/)
        expect(orgSettings).toMatch(/editUser\(row\.email\)/)
    })

    // 4.7 case 30
    it('OrgIntegrations pre-checks every recipient before the mutation and summarizes through visibleAddress', () => {
        expect(orgIntegrations).toMatch(IMPORT('hiddenCharacterTextAnyLength, visibleAddress'))
        const save = body(orgIntegrations, /async function saveEmailChannel\(\) \{/)
        const check = save.indexOf('hiddenCharacterTextAnyLength(recipients[i])')
        expect(check).toBeGreaterThan(-1)
        expect(check).toBeLessThan(save.indexOf('graphqlClient.mutate'))
        expect(save).toContain('`Recipient ${i + 1}: ${hidden}`')
        const summary = body(orgIntegrations, /function emailRecipientsSummary\(/)
        expect(summary).toContain('visibleAddress(')
    })

    // 4.7 case 31
    it('SignUpFlow checks the post-signup email', () => {
        expect(signUpFlow).toMatch(/import \{ hiddenCharacterTextAnyLength \} from '@\/utils\/emailAddresses'/)
        const emailRule = signUpFlow.slice(signUpFlow.indexOf('email: {\n        validator'))
        expect(emailRule.slice(0, 700)).toContain('hiddenCharacterTextAnyLength(value)')
    })

    // 4.7 case 44
    it('DistributionOfOrg pre-checks both contact e-mails and marks the contact line', () => {
        expect(distribution).toMatch(IMPORT('hiddenCharacterTextAnyLength, visibleAddress'))
        for (const [header, form] of [[/async function saveClient \(\) \{/, 'clientForm'], [/async function saveSite \(\) \{/, 'siteForm']] as const) {
            const fn = body(distribution, header)
            const check = fn.indexOf(`hiddenCharacterTextAnyLength(${form}.contact?.email)`)
            expect(check, form).toBeGreaterThan(-1)
            expect(check, form).toBeLessThan(fn.indexOf('graphqlClient.mutate'))
        }
        expect(distribution).toContain('visibleAddress(c?.email)')
    })

    // 4.7 cases 29, 30, 31 and 44 (round 3): the capped call is gone
    it('no component calls the capped hiddenCharacterText(', () => {
        for (const source of [orgSettings, orgIntegrations, signUpFlow, distribution]) {
            expect(source).not.toMatch(/hiddenCharacterText\(/)
        }
    })
})
