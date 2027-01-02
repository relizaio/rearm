import { h, VNodeChild } from 'vue'
import { NTag } from 'naive-ui'

/**
 * The type of an action as the tables show it, with a tag when it is an email action that is stored
 * without recipients: it runs, and nobody gets an email. No tag when the recipients were not read,
 * and none when the recipients are no longer active members; the action's form names those.
 */
export function withNoRecipientsTag (label: string, action: { type?: string; users?: any[] | null }): VNodeChild {
    if (action.type !== 'EMAIL_NOTIFICATION' || action.users === undefined || action.users?.length) return label
    return h('span', [label, ' ', h(NTag, {
        size: 'small',
        type: 'warning',
        bordered: false,
        title: 'This action has no recipients, so nobody gets this email.',
        'data-testid': 'no-recipients-tag'
    }, () => 'NO RECIPIENTS')])
}
