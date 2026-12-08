// FDA premarket (preview) switch (task FDAW-164, merge gate M6): the organization's switch, off by default, and
// the installation's availability above it. While not offered, the FDA screens are hidden and the server refuses
// the acts; while offered, every package says PREVIEW. Nothing here offers by mistake: an unloaded state, a query
// error and the OSS edition all read as all false.
//
// OrgSettings and FdaPremarketSwitchSetting.vue read the organization query through useFdaPremarketSwitch.
// ComponentView and ReleaseView read the child field fdaPremarketSwitch of the object they load (submissionQueries),
// so a member scoped to a component sees what the server lets them do there.
import gql from 'graphql-tag'
import { computed, ComputedRef, Ref, ref, unref, watch } from 'vue'
import graphqlClient from '@/utils/graphql'
import { regulatoryPackagesAvailable } from '@/utils/packageSettings'

export interface FdaPremarketSwitchState {
    available: boolean
    on: boolean
    offered: boolean
    previewText: string | null
}

export const FDA_PREMARKET_SWITCH_FIELDS = 'available on offered previewText'

export const FDA_PREMARKET_SWITCH_OFF: Readonly<FdaPremarketSwitchState> = Object.freeze({
    available: false, on: false, offered: false, previewText: null,
})

export const FDA_PREMARKET_SWITCH_QUERY = gql`
query FdaPremarketSwitch($org: ID!) {
    fdaPremarketSwitch(org: $org) { ${FDA_PREMARKET_SWITCH_FIELDS} }
}`

export const SET_FDA_PREMARKET_SWITCH = gql`
mutation SetFdaPremarketSwitch($org: ID!, $on: Boolean!) {
    setFdaPremarketSwitch(org: $org, on: $on) { ${FDA_PREMARKET_SWITCH_FIELDS} }
}`

/** The state of a served fdaPremarketSwitch object: each flag true only for exactly true; anything else is off. */
export function fdaPremarketSwitchOf (raw: any): FdaPremarketSwitchState {
    if (!raw || typeof raw !== 'object') return { ...FDA_PREMARKET_SWITCH_OFF }
    const previewText = typeof raw.previewText === 'string' && raw.previewText !== '' ? raw.previewText : null
    return { available: raw.available === true, on: raw.on === true, offered: raw.offered === true, previewText }
}

// FDAW-256: the product page's hint, for organization administrators, that the organization's switch hides
// Submissions. Shown only while the installation makes FDA premarket available and the organization has it off:
// an unloaded state, a read error and an installation that does not make it available all read available false.
export const SUBMISSIONS_SWITCH_OFF_HINT_LEAD = 'Submissions are hidden: FDA premarket (preview) is switched off for this organization. You can switch it on under '
export const SUBMISSIONS_SWITCH_OFF_HINT_LINK = 'Organization Settings > Admin Settings > Regulatory'
export const SUBMISSIONS_SWITCH_OFF_HINT_TAIL = '.'

/** FDAW-256: the product page's hint that the organization's switch hides Submissions; administrators only. */
export function submissionsSwitchOffHintShown (state: FdaPremarketSwitchState | null | undefined,
    opts: { isProduct: boolean, isOrgAdmin: boolean, installationType: string | null | undefined }): boolean {
    return opts.isProduct === true && opts.isOrgAdmin === true && regulatoryPackagesAvailable(opts.installationType)
        && state?.available === true && state?.on === false
}

/** "FDA premarket (preview)" while the server sends a preview text, "FDA premarket" otherwise. */
export function fdaPremarketLabel (previewText: string | null | undefined): string {
    return previewText ? 'FDA premarket (preview)' : 'FDA premarket'
}

/**
 * Is FDA premarket offered to this organization (FDAW-231 3.5): the switch query's `offered`, read once with no-cache;
 * false on OSS and with no organization (no query sent), on a refusal and on an error.
 */
export async function fdaPremarketOffered (orgUuid: string | null | undefined,
    installationType: string | null | undefined): Promise<boolean> {
    if (!orgUuid || !regulatoryPackagesAvailable(installationType)) return false
    try {
        const resp: any = await graphqlClient.query({ query: FDA_PREMARKET_SWITCH_QUERY, variables: { org: orgUuid },
            fetchPolicy: 'no-cache' })
        if (resp?.errors?.length) throw new Error('fdaPremarketSwitch refused')
        return fdaPremarketSwitchOf(resp?.data?.fdaPremarketSwitch).offered
    } catch (e) {
        console.warn('Failed to read the FDA premarket switch', e)
        return false
    }
}

export interface FdaPremarketSwitchHandle {
    fdaSwitch: ComputedRef<FdaPremarketSwitchState>
    loaded: Ref<boolean>
    loadError: Ref<boolean>
    reload: () => Promise<void>
    apply: (state: FdaPremarketSwitchState) => void
}

/**
 * The organization's switch, read with no-cache when the edition serves regulatory packages and the organization
 * is known; all false until loaded, on a query error, and on OSS (where the query is never sent). apply() takes
 * the state a setFdaPremarketSwitch answered, so the page follows a change without another read.
 */
export function useFdaPremarketSwitch (orgUuid: Ref<string | null | undefined> | string | null | undefined,
    installationType: Ref<string | null | undefined> | string | null | undefined): FdaPremarketSwitchHandle {
    const state: Ref<FdaPremarketSwitchState> = ref({ ...FDA_PREMARKET_SWITCH_OFF })
    const loaded = ref(false)
    const loadError = ref(false)
    let seq = 0

    async function reload (): Promise<void> {
        const mine = ++seq
        const org = unref(orgUuid)
        state.value = { ...FDA_PREMARKET_SWITCH_OFF }
        loaded.value = false
        loadError.value = false
        if (!org || !regulatoryPackagesAvailable(unref(installationType))) return
        try {
            const resp: any = await graphqlClient.query({ query: FDA_PREMARKET_SWITCH_QUERY, variables: { org },
                fetchPolicy: 'no-cache' })
            if (mine !== seq) return
            if (resp?.errors?.length) throw new Error('fdaPremarketSwitch refused')
            state.value = fdaPremarketSwitchOf(resp?.data?.fdaPremarketSwitch)
            loaded.value = true
        } catch (e) {
            if (mine !== seq) return
            console.warn('Failed to read the FDA premarket switch', e)
            state.value = { ...FDA_PREMARKET_SWITCH_OFF }
            loadError.value = true
        }
    }

    function apply (next: FdaPremarketSwitchState): void {
        seq++
        state.value = fdaPremarketSwitchOf(next)
        loaded.value = true
        loadError.value = false
    }

    watch(() => [unref(orgUuid), unref(installationType)], () => { reload() }, { immediate: true })

    return { fdaSwitch: computed(() => state.value), loaded, loadError, reload, apply }
}
