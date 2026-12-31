import { describe, it, expect } from 'vitest';
import { createHash } from 'crypto';
import { readFileSync } from 'fs';
import { join } from 'path';
import { rootCandidatesOf } from '../../src/services/bom/bomCrudService';
import type { ParsedBom, ParsedBomComponent, ParsedBomDependency } from '../../src/services/bom/bomComponentExtractor';

// FDAW-583 3.10 (FDAW-541 R-3): the root-candidate vectors shared with rearm-saas
// (backend/src/test/resources/root-candidate-vectors.json, read by ArtifactSbomComponentRootVectorsTest).
// The two copies are byte-equal: both tests pin the same sha256, so a one-sided edit fails here or there.
const ROOT_CANDIDATE_VECTORS_SHA256 = '0a33a21cd92e9537cdb1ef6c9637db445b4e81ee23db300eadb92d0ea594222c';

type VectorCase = {
    name: string;
    components: { purl: string; isRoot: boolean }[];
    dependencies: { source: string; target: string }[];
    candidates: string[];
};

const raw = readFileSync(join(__dirname, '..', 'fixtures', 'root-candidate-vectors.json'));
const vectors: { about: string; cases: VectorCase[] } = JSON.parse(raw.toString('utf8'));

function parsedOf(c: VectorCase): ParsedBom {
    const components = c.components.map((x) => ({
        canonicalPurl: x.purl, fullPurl: x.purl, isRoot: x.isRoot,
        type: null, group: null, name: null, version: null, cpe: null, licenses: []
    }) as ParsedBomComponent);
    const dependencies = c.dependencies.map((d) => ({
        sourceCanonicalPurl: d.source, sourceFullPurl: d.source,
        targetCanonicalPurl: d.target, targetFullPurl: d.target,
        relationshipType: 'DEPENDS_ON'
    }) as ParsedBomDependency);
    return { components, dependencies };
}

describe('FDAW-583 root-candidate vectors (shared with rearm-saas)', () => {
    it('the file is the pinned copy, with at least 10 cases', () => {
        expect(createHash('sha256').update(raw).digest('hex')).toBe(ROOT_CANDIDATE_VECTORS_SHA256);
        expect(vectors.cases.length).toBeGreaterThanOrEqual(10);
    });

    it('every case keeps the rules of the file (canonical distinct purls, edges between components, sorted candidates)', () => {
        for (const c of vectors.cases) {
            const purls = c.components.map((x) => x.purl);
            expect(new Set(purls).size, c.name).toBe(purls.length);
            for (const p of purls) expect(p, c.name).toMatch(/^pkg:[^?#\s]+$/);
            for (const d of c.dependencies) {
                expect(purls, c.name).toContain(d.source);
                expect(purls, c.name).toContain(d.target);
            }
            expect([...c.candidates].sort(), c.name).toStrictEqual(c.candidates);
        }
    });

    it.each(vectors.cases.map((c) => [c.name, c] as const))('%s', (_name, c) => {
        expect(rootCandidatesOf(parsedOf(c)).map((x) => x.canonicalPurl)).toStrictEqual(c.candidates);
    });
});
