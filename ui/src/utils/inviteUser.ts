import commonFunctions from '@/utils/commonFunctions'

/** The fallback when the error carries no text of its own (FDAW-259). */
export const INVITE_FAILURE_FALLBACK = 'There was an error sending the invitation'

/**
 * FDAW-259: the text the invite toast shows for a failed inviteUser: the server's own message (a named refusal
 * such as the invalid-address one, or Internal server error with its ref), else the fixed fallback.
 */
export function inviteFailureText (error: unknown): string {
    const text = commonFunctions.extractGraphQLErrorMessage(error)
    return text === 'Unknown error' ? INVITE_FAILURE_FALLBACK : text
}
