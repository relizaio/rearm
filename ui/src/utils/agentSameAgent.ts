// The same-agent rule on the task page (task TPF-390): why a queued task is not being taken (the server's
// notTaken), the person's way past the rule (agentTaskAllowSameAgent), the allowance while it stands, and the
// badge on a sign-off made under one. The sentences about the rule are the server's; the page adds only labels.
import { actorLabel } from './agentActors'
import { SAME_AGENT_ALLOWED, ts } from './agentTaskFormat'

export { SAME_AGENT_ALLOWED }
export const ALLOW_SAME_AGENT_LABEL = 'Allow the same agent'

/** The banner for a task the board says is not being taken: the reason and the server's message; null when none. */
export function notTakenBanner (task: any): { reason: string, message: string } | null {
    const nt = task?.notTaken
    if (!nt || !nt.message) return null
    return { reason: nt.reason, message: nt.message }
}

/**
 * Whether the banner offers the allowance: a person with write on the board (canOperate), and the server says the
 * bar stands. The server decides every other condition and refuses with its own words.
 */
export function offersAllowSameAgent (task: any, canOperate: boolean | null | undefined): boolean {
    return !!canOperate && task?.notTaken?.barStands === true
}

/** The action's payload, or null when the reason is blank (the reason is required). */
export function allowSameAgentPayload (task: any, reason: string | null | undefined): { task: any, reason: string } | null {
    const r = (reason ?? '').trim()
    return task?.uuid && r ? { task, reason: r } : null
}

/** "by <actor>, <when>: <reason>", the parts the allowance carries; blind copies may lack some. */
function allowanceDetail (a: any): string {
    const by = actorLabel(a?.grantedBy)
    const when = a?.grantedAt ? ts(a.grantedAt) : ''
    const head = [by ? `allowed by ${by}` : 'allowed', when].filter(Boolean).join(', ')
    return a?.reason ? `${head}: ${a.reason}` : head
}

/** The badge on a sign-off made under an allowance: its label and who, when and why; null for any other sign-off. */
export function allowanceBadge (signOff: any): { label: string, detail: string } | null {
    const a = signOff?.sameAgentAllowance
    if (!a) return null
    return { label: SAME_AGENT_ALLOWED, detail: allowanceDetail(a) }
}

/** The one line for an allowance that stands on a QUEUED task; null otherwise. */
export function standingAllowanceLine (task: any): string | null {
    const a = task?.sameAgentAllowance
    if (!a || task?.status !== 'QUEUED') return null
    const role = a.role ?? task.role ?? 'the role'
    const by = actorLabel(a.grantedBy)
    const tail = [by ? `allowed by ${by}` : 'allowed', a.reason].filter(Boolean).join(', ')
    return `The agent of the last sign-off may take ${role} again: ${tail}`
}
