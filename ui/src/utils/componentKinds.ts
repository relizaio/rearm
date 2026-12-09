// The kind chosen when a component or a product is created (TPF-308). DOCUMENT can be chosen only there: the server
// fixes it at creation and refuses a change to or from it afterwards. HELM is still set afterwards on the component page.

/** The values of the schema's ComponentKind enum. */
export type ComponentKindName = 'GENERIC' | 'HELM' | 'BOARD_DOCUMENT' | 'DOCUMENT'

export interface CreateKindOption { label: string, value: ComponentKindName }

/** The options of the create dialog's Kind select, in the order they are offered. */
export const CREATE_KIND_OPTIONS: CreateKindOption[] = [
    { label: 'Generic', value: 'GENERIC' },
    { label: 'Document', value: 'DOCUMENT' }
]

/** The choice the create dialog starts with and returns to on reset. */
export const DEFAULT_CREATE_KIND: ComponentKindName = 'GENERIC'

export const CREATE_KIND_HELP = 'A document component holds documents such as a system model or a threat model; ' +
    'the files of its releases are not scanned. The kind cannot be changed afterwards. ' +
    'Add a Specification or Compliance document identifier so that its releases can describe other releases.'

/**
 * The create input for a form and the chosen kind. The kind is sent only when it is DOCUMENT; otherwise the input has
 * no kind key at all, as before the choice existed, and the server takes GENERIC.
 */
export function withCreateKind<T extends object> (form: T, kind: ComponentKindName | null | undefined): T & { kind?: ComponentKindName } {
    const { kind: _formKind, ...rest } = form as T & { kind?: unknown }
    return (kind === 'DOCUMENT' ? { ...rest, kind } : rest) as T & { kind?: ComponentKindName }
}
