/**
 * The fields of an action (ReleaseOutputEventInput), as GraphQL selection text. One list for what a
 * save sends and what a read selects, so the two cannot differ. A plain template literal on purpose:
 * scripts/validate-graphql.mjs resolves it inside the documents that use it.
 */
export const OUTPUT_EVENT_FIELDS_GQL = `
    uuid
    name
    type
    toReleaseLifecycle
    integration
    users
    notificationMessage
    vcs
    eventType
    clientPayload
    celClientPayload
    schedule
    includeSuppressed
    snapshotApprovalEntry
    snapshotLifecycle
    approvedEnvironment
    checkName
    lockScope
    lockUnlockLevel
    lockAttestationRequirement
    lockReason
`

export const OUTPUT_EVENT_FIELDS: string[] = OUTPUT_EVENT_FIELDS_GQL.trim().split(/\s+/)

/**
 * The input of one action from a form row or a row the server returned: every listed field that holds
 * a value. Empty text and null are left out, `false` is sent, `users` is always a list.
 */
export function outputEventInput (row: any): any {
    const input: any = { users: [] }
    for (const field of OUTPUT_EVENT_FIELDS) {
        const value = row[field]
        if (value !== undefined && value !== null && value !== '') input[field] = value
    }
    return input
}
