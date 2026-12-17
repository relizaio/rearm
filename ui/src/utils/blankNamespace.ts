import { DEFAULT_NAMESPACE } from '@/utils/instanceNamespaceFilter'

/** The message of the add form when the namespace input holds nothing but blanks. */
export const BLANK_NAMESPACE_MESSAGE = `Namespace is required, use '${DEFAULT_NAMESPACE}' for the default one`

/** True for null, undefined, the empty text and a text of whitespace only. */
export function isBlankNamespace (namespace: string | null | undefined): boolean {
    return namespace === null || namespace === undefined || namespace.trim() === ''
}

/**
 * A blank namespace reads as the default one; any other text is returned untouched, not trimmed.
 * Used by the add form and by the store action that sends new product plan entries.
 */
export function namespaceOrDefault (namespace: string | null | undefined): string {
    return isBlankNamespace(namespace) ? DEFAULT_NAMESPACE : (namespace as string)
}
