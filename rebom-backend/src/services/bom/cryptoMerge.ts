import { logger } from '../../logger';

// CBOM-23 (T9, design CBOM-5 3.3 to 3.7): the helpers a merge needs to keep crypto assets and
// curated documents in their place. Pure functions over documents: each returns its input itself
// when nothing changes, and a copy on the changed path otherwise.

/** CycloneDX component type of a crypto asset. */
export const CRYPTOGRAPHIC_ASSET_TYPE = 'cryptographic-asset'

/** The metadata property that marks a curated (hand-written) CBOM, with the value exactly `true` (CBOM-1 3.3). */
export const CBOM_CURATED_PROPERTY = 'reliza:cbom:curated'

/** The bom-ref prefix every node of a curated CBOM carries (CBOM-1 3.3). */
export const CURATED_BOM_REF_PREFIX = 'curated/'

/** Path segment of CRYPTO_REF_FIELDS: every entry of the array at this point. */
export const EACH_ENTRY = '[]'

/**
 * Every ref-typed field of `cryptoProperties` in the CycloneDX 1.6 schema, as a path from
 * `cryptoProperties`; EACH_ENTRY steps into every entry of an array.
 */
export const CRYPTO_REF_FIELDS: ReadonlyArray<ReadonlyArray<string>> = [
  ['relatedCryptoMaterialProperties', 'algorithmRef'],
  ['relatedCryptoMaterialProperties', 'securedBy', 'algorithmRef'],
  ['certificateProperties', 'signatureAlgorithmRef'],
  ['certificateProperties', 'subjectPublicKeyRef'],
  ['protocolProperties', 'cipherSuites', EACH_ENTRY, 'algorithms', EACH_ENTRY],
  ['protocolProperties', 'cryptoRefArray', EACH_ENTRY],
  ['protocolProperties', 'ikev2TransformTypes', 'encr', EACH_ENTRY],
  ['protocolProperties', 'ikev2TransformTypes', 'prf', EACH_ENTRY],
  ['protocolProperties', 'ikev2TransformTypes', 'integ', EACH_ENTRY],
  ['protocolProperties', 'ikev2TransformTypes', 'ke', EACH_ENTRY],
  ['protocolProperties', 'ikev2TransformTypes', 'auth', EACH_ENTRY]
]

function isPlainObject(value: any): boolean {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

export function isCryptoAsset(component: any): boolean {
  return isPlainObject(component) && component.type === CRYPTOGRAPHIC_ASSET_TYPE
}

/** `list` with fn applied to each entry; the same list when fn returns every entry itself. */
function mapIfChanged(list: any, fn: (entry: any) => any): any {
  if (!Array.isArray(list)) return list
  let out: any[] | null = null
  list.forEach((entry, i) => {
    const next = fn(entry)
    if (next !== entry && out === null) out = list.slice(0, i)
    if (out !== null) out.push(next)
  })
  return out ?? list
}

/** The key rearm-cli merge-boms folds a component by: its purl, else its bom-ref, else none. */
export function mergeBomsKey(component: any): string {
  if (typeof component?.purl === 'string' && component.purl !== '') return component.purl
  if (typeof component?.['bom-ref'] === 'string') return component['bom-ref']
  return ''
}

// ---------------------------------------------------------------------------------------------
// 3.5: refs inside cryptoProperties follow a renamed node.
// ---------------------------------------------------------------------------------------------

function renameAt(value: any, path: ReadonlyArray<string>, at: number, renamed: Map<string, string>): any {
  if (at === path.length) return typeof value === 'string' && renamed.has(value) ? renamed.get(value) : value
  const segment = path[at]
  if (segment === EACH_ENTRY) return mapIfChanged(value, (entry: any) => renameAt(entry, path, at + 1, renamed))
  if (!isPlainObject(value) || !(segment in value)) return value
  const child = renameAt(value[segment], path, at + 1, renamed)
  return child === value[segment] ? value : { ...value, [segment]: child }
}

/**
 * Every string in a CRYPTO_REF_FIELDS field of a component at any depth (under `metadata.component`
 * and `components[]`) that is a key of `renamed`, replaced by its new name. A value that is not a
 * string, or a field of another shape, is left as it is. The input itself when nothing is renamed.
 */
export function renameCryptoRefs(bom: any, renamed: Map<string, string>): any {
  if (!isPlainObject(bom) || !(renamed instanceof Map) || renamed.size === 0) return bom
  const visit = (node: any): any => {
    if (!isPlainObject(node)) return node
    let next = node
    if (isPlainObject(node.cryptoProperties)) {
      const props = CRYPTO_REF_FIELDS.reduce((cp: any, path) => renameAt(cp, path, 0, renamed), node.cryptoProperties)
      if (props !== node.cryptoProperties) next = { ...node, cryptoProperties: props }
    }
    const children = mapIfChanged(node.components, visit)
    if (children !== node.components) next = { ...next, components: children }
    return next
  }
  const root = bom.metadata?.component
  const rootOut = visit(root)
  const components = mapIfChanged(bom.components, visit)
  if (rootOut === root && components === bom.components) return bom
  const out = { ...bom }
  if (rootOut !== root) out.metadata = { ...bom.metadata, component: rootOut }
  if (components !== bom.components) out.components = components
  return out
}

// ---------------------------------------------------------------------------------------------
// 3.7: curated inputs last, curated nodes last.
// ---------------------------------------------------------------------------------------------

/** Whether the input's `metadata.properties` holds CBOM_CURATED_PROPERTY with the value exactly `true`. */
export function isCuratedInput(bom: any): boolean {
  const props = bom?.metadata?.properties
  return Array.isArray(props) && props.some((p: any) => isPlainObject(p) && p.name === CBOM_CURATED_PROPERTY && p.value === 'true')
}

/**
 * The stable partition of the inputs as indexes: the inputs that are not curated in their order,
 * then the curated ones in their order. The identity when none is curated.
 */
export function curatedLastOrder(inputs: any[]): number[] {
  const list = Array.isArray(inputs) ? inputs : []
  const curated: number[] = []
  const other: number[] = []
  list.forEach((input, i) => (isCuratedInput(input) ? curated : other).push(i))
  return [...other, ...curated]
}

/** `list` read in `order` (from curatedLastOrder); the list itself when the order moves nothing. */
export function inOrder<T>(list: T[], order: number[]): T[] {
  if (!Array.isArray(list) || order.every((from, i) => from === i)) return list
  return order.map(from => list[from])
}

/** The inputs with the curated ones last (curatedLastOrder); the same array when none moves. */
export function curatedLast(inputs: any[]): any[] {
  return inOrder(inputs, curatedLastOrder(inputs))
}

function topLevelKeys(bom: any): string[] {
  const keys: string[] = []
  const add = (c: any) => {
    const key = isPlainObject(c) ? mergeBomsKey(c) : ''
    if (key !== '') keys.push(key)
  }
  add(bom?.metadata?.component)
  if (Array.isArray(bom?.components)) bom.components.forEach(add)
  return keys
}

/**
 * The merge-boms keys of the root and of every top-level component of the curated inputs, without
 * those any other input holds on its root or a top-level component (the CLI folded those into the
 * other input's node).
 */
export function curatedOnlyKeys(inputs: any[]): Set<string> {
  const curated = new Set<string>()
  const other = new Set<string>()
  for (const input of Array.isArray(inputs) ? inputs : []) {
    const target = isCuratedInput(input) ? curated : other
    topLevelKeys(input).forEach(k => target.add(k))
  }
  other.forEach(k => curated.delete(k))
  return curated
}

function isCuratedNode(component: any, keys: Set<string>): boolean {
  if (!isPlainObject(component)) return false
  const key = mergeBomsKey(component)
  if (key !== '' && keys.has(key)) return true
  const ref = component['bom-ref']
  return typeof ref === 'string' && ref.startsWith(CURATED_BOM_REF_PREFIX)
}

/**
 * The stable partition of `bom.components` (top level only): the components that are not curated
 * nodes in their order, then the curated nodes in their order. A curated node has its merge-boms
 * key in `keys` or a bom-ref that starts with CURATED_BOM_REF_PREFIX. The input itself when nothing moves.
 */
export function curatedNodesLast(bom: any, keys: Set<string>): any {
  if (!isPlainObject(bom) || !Array.isArray(bom.components)) return bom
  const curated: any[] = []
  const other: any[] = []
  bom.components.forEach((c: any) => (isCuratedNode(c, keys) ? curated : other).push(c))
  const components = [...other, ...curated]
  if (components.every((c, i) => c === bom.components[i])) return bom
  logger.info(`curated nodes last: ${curated.length} curated top-level components placed after the others`)
  return { ...bom, components }
}

// ---------------------------------------------------------------------------------------------
// 3.7: the frame field merge-boms drops.
// ---------------------------------------------------------------------------------------------

export type FrameRestoreResult = {
  bom: any,
  restored: number
}

/**
 * Every `evidence.callstack.frames[]` entry of a component at any depth (under `metadata.component`
 * and `components[]`) that is an object without a `module` key gets `module: ''`, the one required
 * field of a frame, which merge-boms writes only when it is not empty. The count is logged at info.
 */
export function restoreFrameModules(bom: any): FrameRestoreResult {
  if (!isPlainObject(bom)) return { bom, restored: 0 }
  let restored = 0
  const visit = (node: any): any => {
    if (!isPlainObject(node)) return node
    let next = node
    const callstack = node.evidence?.callstack
    if (isPlainObject(callstack)) {
      const frames = mapIfChanged(callstack.frames, (f: any) => {
        if (!isPlainObject(f) || 'module' in f) return f
        restored++
        return { ...f, module: '' }
      })
      if (frames !== callstack.frames) next = { ...node, evidence: { ...node.evidence, callstack: { ...callstack, frames } } }
    }
    const children = mapIfChanged(node.components, visit)
    if (children !== node.components) next = { ...next, components: children }
    return next
  }
  const root = bom.metadata?.component
  const rootOut = visit(root)
  const components = mapIfChanged(bom.components, visit)
  if (!restored) return { bom, restored: 0 }
  logger.info(`frame module restore: ${restored} call-stack frames without module given an empty module`)
  const out = { ...bom }
  if (rootOut !== root) out.metadata = { ...bom.metadata, component: rootOut }
  if (components !== bom.components) out.components = components
  return { bom: out, restored }
}
