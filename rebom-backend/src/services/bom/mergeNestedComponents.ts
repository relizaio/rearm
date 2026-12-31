import canonicalize from 'canonicalize';
import { createHash } from 'crypto';
import { PackageURL } from 'packageurl-js';
import { logger } from '../../logger';
import { BomStructure } from '../../types';
import { bomRefOf, mergeBomsKey, renameReferences, serviceBomRefs } from './bomProcessingService';

/**
 * What rearm-cli merge-boms keeps of a component that holds components depends on the structure. Under FLAT it keeps the
 * first copy of a key (package URL, else bom-ref) with what that copy holds; under HIERARCHICAL it puts the top level of
 * an input below the root of that input, in the place of what the root holds. The functions here arrange the inputs
 * before the command so that every component of theirs is in the merged document, and hold the result to the number of
 * levels a stored document may have. None of them changes an object it is given.
 */

/** The inputs as the command gets them, and the components rebom adds to the top level of its result. */
export interface ArrangedInputs {
  inputs: any[];
  addToTopLevel: any[];
}

export function arrangeNestedComponents(inputs: any[], structure: string | undefined): ArrangedInputs {
  return structure === BomStructure.HIERARCHICAL
    ? moveOutOfRoots(inputs)
    : gatherUnderFirstCopies(inputs);
}

function isObject(value: any): boolean {
  return value !== null && typeof value === 'object';
}

/** One empty list for all, never written to, so that two of them compare as the same. */
const NOTHING: any[] = [];

function heldBy(holder: any): any[] {
  return Array.isArray(holder?.components) ? holder.components : NOTHING;
}

function appendAll(list: any[], added: any[]): void {
  for (const entry of added) list.push(entry);
}

function hasPurl(component: any): boolean {
  return typeof component.purl === 'string' && component.purl !== '';
}

function labelOf(component: any): string {
  return JSON.stringify([component.group ?? '', component.name ?? '', component.version ?? '']);
}

/** What tells two components without a package URL apart in a merge: beside name and version the group and the CPE. */
export function identityWithoutPurl(component: any): string {
  return JSON.stringify([component.group ?? '', component.name, component.version, component.cpe ?? '']);
}

/** The node with another list of components, or without one when the list is empty. */
function withHeld(component: any, held: any[]): any {
  const { components, ...own } = component;
  return held.length > 0 ? { ...own, components: held } : own;
}

/**
 * HIERARCHICAL: what the root of an input holds joins the top level of that input. An input without a root has no place
 * in the tree the command builds and would shift the roots of the others, so it goes last and empty, and its components
 * are added to the top level of the result.
 */
function moveOutOfRoots(inputs: any[]): ArrangedInputs {
  const rooted: any[] = [];
  const rootless: any[] = [];
  const addToTopLevel: any[] = [];
  for (const input of inputs) {
    const root = input?.metadata?.component;
    if (!isObject(root)) {
      appendAll(addToTopLevel, heldBy(input));
      rootless.push({ ...input, components: [] });
      continue;
    }
    const held = heldBy(root);
    rooted.push(held.length === 0 ? input : {
      ...input,
      metadata: { ...input.metadata, component: withHeld(root, []) },
      components: heldBy(input).concat(held)
    });
  }
  return { inputs: rooted.concat(rootless), addToTopLevel };
}

/** A component the command compares with the others, and what it holds when the command gets it. */
class Slot {
  private held: any[] | null = null;

  constructor(private readonly component: any) {}

  get hasPurl(): boolean {
    return hasPurl(this.component);
  }

  /** Whether this one is lost when the command keeps `first` for it, though their keys are equal. */
  isOtherThan(first: Slot): boolean {
    if (this.hasPurl === first.hasPurl) return false;
    return this.hasPurl || this.label !== first.label;
  }

  get label(): string {
    return labelOf(this.component);
  }

  get key(): string {
    return mergeBomsKey(this.component);
  }

  get ref(): string | undefined {
    return bomRefOf(this.component);
  }

  /** What the component holds, which it holds no more. */
  takeHeld(): any[] {
    const held = this.held ?? heldBy(this.component);
    if (held.length > 0) this.held = [];
    return held;
  }

  add(components: any[]): void {
    this.held = this.held ?? heldBy(this.component).slice();
    appendAll(this.held, components);
  }

  result(): any {
    return this.held === null ? this.component : withHeld(this.component, this.held);
  }
}

/**
 * FLAT: the command goes through the roots of all inputs, then through their top levels, and keeps the first copy of a
 * key. What a later copy holds is added to that first copy, and the references of its input to the later copy name the
 * first one. What a component without a key holds joins the top level of its input, since the command drops the
 * component. A component with a package URL and one without, whose bom-ref is that package URL, have one key: the
 * later one is added to the result when the first one does not stand for it. One pass over the inputs.
 */
function gatherUnderFirstCopies(inputs: any[]): ArrangedInputs {
  const firstOf = new Map<string, Slot>();
  const apart = new Map<string, Slot>();
  const renamedOf: Map<string, string>[] = inputs.map(() => new Map<string, string>());
  const settle = (slot: Slot, i: number, topLevel: Slot[]) => {
    if (slot.key === '') {
      for (const component of slot.takeHeld()) if (isObject(component)) topLevel.push(new Slot(component));
      return;
    }
    let first = firstOf.get(slot.key);
    if (!first) {
      firstOf.set(slot.key, slot);
      return;
    }
    if (slot.isOtherThan(first)) {
      const other = JSON.stringify([slot.key, slot.hasPurl || slot.label]);
      first = apart.get(other);
      if (!first) {
        apart.set(other, slot);
        return;
      }
    }
    const held = slot.takeHeld();
    if (held.length === 0) return;
    first.add(held);
    if (slot.ref && first.ref && slot.ref !== first.ref) renamedOf[i].set(slot.ref, first.ref);
  };

  const topLevels: Slot[][] = inputs.map((input) => heldBy(input).filter(isObject).map((component) => new Slot(component)));
  const roots: (Slot | null)[] = inputs.map((input) =>
    isObject(input?.metadata?.component) ? new Slot(input.metadata.component) : null);
  roots.forEach((root, i) => { if (root) settle(root, i, topLevels[i]); });
  // A list grows while it is read: by what its components without a key hold.
  topLevels.forEach((topLevel, i) => {
    for (let n = 0; n < topLevel.length; n++) settle(topLevel[n], i, topLevel);
  });

  const added = new Set(apart.values());
  const arrangedInputs = inputs.map((input, i) => {
    const root = roots[i]?.result();
    const components = topLevels[i].filter((slot) => !added.has(slot)).map((slot) => slot.result());
    const before = heldBy(input);
    const sameComponents = components.length === before.length && components.every((component, n) => component === before[n]);
    const sameRoot = !roots[i] || root === input.metadata.component;
    if (sameComponents && sameRoot && renamedOf[i].size === 0) return input;
    const arranged = renamedOf[i].size > 0 ? renameReferences(input, renamedOf[i]) : { ...input };
    if (!sameRoot) arranged.metadata = { ...input.metadata, component: root };
    if (!sameComponents) arranged.components = components;
    return arranged;
  });
  return { inputs: arrangedInputs, addToTopLevel: Array.from(added, (slot) => slot.result()) };
}

/**
 * Gives a component a bom-ref of its own when another package of the merge has that bom-ref already. Tools number
 * their bom-refs or name them after a line of a file, so two inputs can use one bom-ref for two packages, and
 * dedupeBomRefs reads two components of one bom-ref as copies of each other. In the input every reference to the bom-ref
 * follows, to the root or else the first component of that input that has it. The roots come first. Two components are
 * the same package when their package URLs are equal or, where one has none, their group, name, version and CPE.
 */
export function separateSharedBomRefs(inputs: any[]): any[] {
  // `<bom-ref>\0<package>` to the bom-ref that package has in the merge.
  const refOf = new Map<string, string>();
  // `<bom-ref in the merge>\0<purl or cpe>` to the package URL or CPE it stands for.
  const exactOf = new Map<string, string>();
  const inUse = new Set<string>();
  const taken = new Set<string>();
  const nextNumber = new Map<string, number>();
  const walked: any[][] = inputs.map(nestedAndTopLevelOf);
  inputs.forEach((input, i) => {
    walked[i].forEach((component) => { const ref = bomRefOf(component); if (ref) taken.add(ref); });
    if (Array.isArray(input?.services)) input.services.forEach((service: any) => serviceBomRefs(service, taken));
    const rootRef = bomRefOf(input?.metadata?.component);
    if (rootRef) taken.add(rootRef);
  });

  /** The bom-ref for a component: its own when the first package that has it is the same one. */
  const settle = (component: any): string => {
    const ref = bomRefOf(component)!;
    const { sameAs, known, exact } = packageNames(component);
    // One without a package URL or CPE stands for the first exact name that joins it, not for a second one.
    const free = (found: string | undefined) => found !== undefined
      && (exact === undefined || (exactOf.get(`${found}\u0000${exact.kind}`) ?? exact.name) === exact.name);
    let settled = sameAs.map((name) => refOf.get(`${ref}\u0000${name}`)).find(free);
    if (settled === undefined) {
      settled = ref;
      if (inUse.has(ref)) {
        let n = nextNumber.get(ref) ?? 2;
        while (taken.has(`${ref}#${n}`)) n++;
        nextNumber.set(ref, n + 1);
        settled = `${ref}#${n}`;
        taken.add(settled);
      }
      inUse.add(ref);
    }
    if (exact) exactOf.set(`${settled}\u0000${exact.kind}`, exact.name);
    for (const name of known) {
      const key = `${ref}\u0000${name}`;
      if (!refOf.has(key)) refOf.set(key, settled);
    }
    return settled;
  };

  const rootRefs = inputs.map((input) => (bomRefOf(input?.metadata?.component) ? settle(input.metadata.component) : undefined));
  let separated = 0;
  const out = inputs.map((input, i) => {
    const renamed = new Map<string, string>();
    const own = new Map<string, string>();
    const rootRef = bomRefOf(input?.metadata?.component);
    const newRefs = new Map<any, string>();
    if (rootRef) {
      const settled = rootRefs[i]!;
      own.set(rootRef, settled);
      if (settled !== rootRef) {
        renamed.set(rootRef, settled);
        newRefs.set(input.metadata.component, settled);
      }
    }
    for (const component of walked[i]) {
      const ref = bomRefOf(component);
      if (!ref) continue;
      const settled = settle(component);
      if (!own.has(ref)) {
        own.set(ref, settled);
        if (settled !== ref) renamed.set(ref, settled);
      }
      if (settled !== ref) newRefs.set(component, settled);
    }
    if (newRefs.size === 0) return input;
    separated += newRefs.size;
    const rename = (component: any): any => {
      if (!isObject(component)) return component;
      const held = Array.isArray(component.components) ? component.components.map(rename) : undefined;
      const ref = newRefs.get(component);
      return { ...component, ...(ref ? { 'bom-ref': ref } : {}), ...(held ? { components: held } : {}) };
    };
    const renamedInput = renameReferences(input, renamed);
    if (Array.isArray(input.components)) renamedInput.components = input.components.map(rename);
    if (isObject(input.metadata?.component)) {
      renamedInput.metadata = { ...input.metadata, component: rename(input.metadata.component) };
    }
    return renamedInput;
  });
  if (separated === 0) return inputs;
  logger.info({ components: separated }, 'components given a bom-ref of their own: another package of the merge has theirs');
  return out;
}

/** Every component of an input but the root, at every level, whatever the depth. */
function nestedAndTopLevelOf(input: any): any[] {
  const found: any[] = [];
  const open: any[][] = [heldBy(input), heldBy(input?.metadata?.component)];
  while (open.length > 0) {
    for (const component of open.pop()!) {
      if (!isObject(component)) continue;
      found.push(component);
      if (heldBy(component).length > 0) open.push(component.components);
    }
  }
  return found;
}

/**
 * The names by which a component is the same package as another one: `known` are those it gives, `sameAs` those it
 * looks for in the others; `exact` is its package URL, else its CPE.
 */
function packageNames(component: any): { sameAs: string[]; known: string[]; exact?: { kind: 'purl' | 'cpe'; name: string } } {
  const label = labelOf(component);
  const anyWithoutPurl = `without purl ${label}`;
  const anyWithPurl = `with purl ${label}`;
  if (hasPurl(component)) {
    const purl = `purl ${normalizedPurl(component.purl)}`;
    return { sameAs: [purl, anyWithoutPurl], known: [purl, anyWithPurl], exact: { kind: 'purl', name: purl } };
  }
  const noCpe = `without cpe ${label}`;
  if (typeof component.cpe !== 'string' || component.cpe === '') {
    return { sameAs: [anyWithoutPurl, anyWithPurl], known: [noCpe, anyWithoutPurl] };
  }
  const cpe = `cpe ${component.cpe} ${label}`;
  return { sameAs: [cpe, noCpe, anyWithPurl], known: [cpe, anyWithoutPurl], exact: { kind: 'cpe', name: cpe } };
}

function normalizedPurl(purl: string): string {
  try {
    return PackageURL.fromString(purl).toString();
  } catch {
    return purl;
  }
}

/**
 * The document with no component above `maxLevel`: a component that lies deeper moves, with what it holds, to the end
 * of the top level. A document within the limit comes back as it is. No recursion, so its depth costs no call stack.
 */
export function withinNestingLevels(bom: any, maxLevel: number): { bom: any; moved: number } {
  const root = bom?.metadata?.component;
  if (deepestLevel(bom) <= maxLevel) return { bom, moved: 0 };

  let moved = 0;
  const topLevel = heldBy(bom).slice();
  const cut = (top: any, topLevelOfIt: number): any => {
    const copy = { ...top };
    const open: { node: any; level: number }[] = [{ node: copy, level: topLevelOfIt }];
    while (open.length > 0) {
      const { node, level } = open.pop()!;
      const held = heldBy(node);
      if (held.length === 0) continue;
      if (level === maxLevel) {
        moved += held.length;
        appendAll(topLevel, held);
        delete node.components;
        continue;
      }
      node.components = held.map((component) => (isObject(component) ? { ...component } : component));
      for (const component of node.components) if (isObject(component)) open.push({ node: component, level: level + 1 });
    }
    return copy;
  };

  const out: any = { ...bom };
  if (isObject(root)) out.metadata = { ...bom.metadata, component: cut(root, 0) };
  // The list grows by what is moved to its end while it is read.
  for (let i = 0; i < topLevel.length; i++) if (isObject(topLevel[i])) topLevel[i] = cut(topLevel[i], 1);
  out.components = topLevel;
  return { bom: out, moved };
}

function deepestLevel(bom: any): number {
  let deepest = 0;
  const open: { held: any[]; level: number }[] = [
    { held: heldBy(bom), level: 1 },
    { held: heldBy(bom?.metadata?.component), level: 1 }
  ];
  while (open.length > 0) {
    const { held, level } = open.pop()!;
    if (held.length > 0 && level > deepest) deepest = level;
    for (const component of held) {
      if (heldBy(component).length > 0) open.push({ held: component.components, level: level + 1 });
    }
  }
  return deepest;
}

/**
 * The document with each list of components free of repeats, at every level: CycloneDX takes no two equal entries in
 * one list, and joining what several copies hold can bring them together. The first one stays. A document without
 * repeats comes back as it is.
 */
export function dropRepeatedComponents(bom: any): any {
  const root = bom?.metadata?.component;
  const top = distinctComponents(heldBy(bom));
  const ofRoot = distinctComponents(heldBy(root));
  if (top.list === heldBy(bom) && ofRoot.list === heldBy(root)) return bom;
  const out = { ...bom, components: top.list };
  if (ofRoot.list !== heldBy(root)) out.metadata = { ...bom.metadata, component: { ...root, components: ofRoot.list } };
  return out;
}

/** The entries of one list without repeats, the same list when it has none, and the digest of each entry kept. */
function distinctComponents(components: any[]): { list: any[]; digests: string[] } {
  const seen = new Set<string>();
  const list: any[] = [];
  let changed = false;
  for (const component of components) {
    const held = distinctComponents(heldBy(component));
    const kept = held.list === heldBy(component) ? component : { ...component, components: held.list };
    // What the component holds goes in by its digests, so each component is read once whatever its depth.
    const own = isObject(component) && Array.isArray(component.components) ? { ...component, components: held.digests } : component;
    const digest = createHash('sha256').update(canonicalize(own) ?? '').digest('hex');
    if (seen.has(digest)) {
      changed = true;
      continue;
    }
    seen.add(digest);
    if (kept !== component) changed = true;
    list.push(kept);
  }
  return { list: changed ? list : components, digests: Array.from(seen) };
}
