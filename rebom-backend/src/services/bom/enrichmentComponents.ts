import { ComponentEntry, hasNestedComponents, walkComponents } from './bomComponentExtractor';

/** A document as the enrichment command gets it, and what is needed to read its answer. */
export interface FlatForEnrichment {
  /** The document with every component at the top level, each without what it holds. */
  bom: any;
  /** The document itself, whose tree the answer goes back into. */
  source: any;
  /** The components of the source in the order of the flat list; the root is not one of them. */
  entries: ComponentEntry[];
}

/** The fields that say which component an entry of the answer is about. */
const SENT_FIELDS = ['purl', 'bom-ref', 'name', 'version'] as const;

/**
 * The flat form of a document that nests components, or null for one that does not: the command reads its top level
 * as it is. The entries leave without their `components`, so the size of the list is that of the document.
 */
export function flatForEnrichment(bom: any): FlatForEnrichment | null {
  const all = walkComponents(bom);
  if (!hasNestedComponents(all)) return null;
  const entries = all.filter((entry) => !entry.isRoot);
  const flat: any = { ...bom, components: entries.map((entry) => withoutHeld(entry.component)) };
  if (bom.metadata?.component) {
    flat.metadata = { ...bom.metadata, component: withoutHeld(bom.metadata.component) };
  }
  return { bom: flat, source: bom, entries };
}

/**
 * The answer of the command as a document with the tree of the source. The answer must list the components that were
 * sent: at each position the same package URL, bom-ref, name and version, and no component more or less. Anything else
 * throws. What a component holds always comes from the source, never from the answer.
 */
export function withEnrichedComponents(sent: FlatForEnrichment, answer: any): any {
  const answered: any = Array.isArray(answer?.components) ? answer.components : [];
  if (answered.length !== sent.entries.length) {
    throw new Error(`The enrichment answered ${answered.length} components for ${sent.entries.length}; the SBOM stays as it is`);
  }
  const root = sent.source.metadata?.component;
  const answeredRoot = answer.metadata?.component;
  if (root && !isSameComponent(root, answeredRoot)) {
    throw new Error('The enrichment answered another root component; the SBOM stays as it is');
  }

  const components: any[] = [];
  const rootComponents: any[] = [];
  const nodes = new Map<ComponentEntry, any>();
  sent.entries.forEach((entry, i) => {
    if (!isSameComponent(entry.component, answered[i])) {
      throw new Error(`The enrichment answered another component at position ${i + 1}; the SBOM stays as it is`);
    }
    const node = withoutHeld(answered[i]);
    nodes.set(entry, node);
    if (entry.holder === null) components.push(node);
    else if (entry.holder.isRoot) rootComponents.push(node);
    else {
      const holder = nodes.get(entry.holder);
      holder.components = holder.components ?? [];
      holder.components.push(node);
    }
  });

  const out: any = { ...answer, components };
  if (rootComponents.length > 0) {
    out.metadata = { ...answer.metadata, component: { ...answeredRoot, components: rootComponents } };
  }
  return out;
}

function withoutHeld(component: any): any {
  const { components, ...own } = component;
  return own;
}

/** The command writes an absent field and an empty one alike. */
function isSameComponent(sent: any, answered: any): boolean {
  return answered !== null && typeof answered === 'object'
    && SENT_FIELDS.every((field) => (sent[field] ?? '') === (answered[field] ?? ''));
}
