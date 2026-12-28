import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { logger } from '../../src/logger';
import { parseBom } from '../../src/services/bom/bomComponentExtractor';
import {
    augmentBomForStorage,
    augmentBomWithComponentContext,
    establishPurl,
    fillAttachedRoots,
    foldReleaseRoots
} from '../../src/services/bom/bomProcessingService';
import { BomValidationError } from '../../src/types/errors';

/**
 * The package URL of the product (the root component) is written as pkg:generic when its own cannot be
 * read or built under the rules of its type; one that can keeps its type and its text.
 */

const RELEASE = { group: 'Example Org', name: 'my app', version: 'v1.2', belongsTo: 'RELEASE' };
const options = (overrides: any = {}): any => ({ ...RELEASE, ...overrides });
const LONG_NAMESPACE = 'a'.repeat(1100);

function upload(purl: unknown): any {
    const root: any = { type: 'application', name: 'tool', version: 'v1.2.0', 'bom-ref': 'root', purl };
    return {
        bomFormat: 'CycloneDX', specVersion: '1.6', version: 1,
        metadata: { component: root },
        components: [{ type: 'library', name: 'lib', version: '1.0.0', purl: 'pkg:npm/lib@1.0.0', 'bom-ref': 'lib' }],
        dependencies: [{ ref: 'root', dependsOn: ['lib'] }, { ref: 'lib', dependsOn: [] }]
    };
}

let warn: any;
beforeEach(() => { warn = vi.spyOn(logger, 'warn').mockImplementation((() => undefined) as any); });
afterEach(() => { vi.restoreAllMocks(); });

describe('establishPurl writes the product as generic', () => {
    // purl of the document, options over RELEASE, result, refusedAt, source, statedType
    const GENERIC: [string, unknown, any, string, string, string, string | undefined][] = [
        ['a Go version of the release without three numbers', 'pkg:golang/example.com/tool@v1.2.0', {},
            'pkg:generic/example.com/tool@v1.2?belongsto=RELEASE', 'BUILD', 'SBOM', 'golang'],
        ['a Go product named app', 'pkg:golang/example.com/app@v1.2.0', {},
            'pkg:generic/example.com/my%20app@v1.2?belongsto=RELEASE', 'BUILD', 'SBOM', 'golang'],
        ['a Go product named .', 'pkg:golang/example.com/.@v1', { version: '1.0.0' },
            'pkg:generic/example.com/my%20app@1.0.0?belongsto=RELEASE', 'READ', 'SBOM', 'golang'],
        ['a Go version of the document without three numbers', 'pkg:golang/example.com/tool@v1', { version: '1.0.0' },
            'pkg:generic/example.com/tool@1.0.0?belongsto=RELEASE', 'READ', 'SBOM', 'golang'],
        ['a Swift product without a namespace', 'pkg:swift/swift@latest', { version: '6.0' },
            'pkg:generic/Example%20Org/swift@6.0?belongsto=RELEASE', 'READ', 'SBOM', 'swift'],
        ['a CRAN product without a version', 'pkg:cran/A3', { version: '1.0' },
            'pkg:generic/Example%20Org/A3@1.0?belongsto=RELEASE', 'READ', 'SBOM', 'cran'],
        ['an OCI product with a namespace', 'pkg:oci/ns/img@sha256:ab', { version: '1.0' },
            'pkg:generic/ns/img@1.0?belongsto=RELEASE', 'READ', 'SBOM', 'oci'],
        ['a Conan product with a namespace', 'pkg:conan/ns/zlib@1.3', { version: '1.3' },
            'pkg:generic/ns/zlib@1.3?belongsto=RELEASE', 'READ', 'SBOM', 'conan'],
        ['an MLflow product with a namespace', 'pkg:mlflow/ns/model@1', { version: '1' },
            'pkg:generic/ns/model@1?belongsto=RELEASE', 'READ', 'SBOM', 'mlflow'],
        ['a Pub product with a dot in its name', 'pkg:pub/foo.bar@1.0', { version: '1.0' },
            'pkg:generic/Example%20Org/foo.bar@1.0?belongsto=RELEASE', 'READ', 'SBOM', 'pub'],
        ['a Maven product without a group', 'pkg:maven/commons-io@2.11', { version: '2.11' },
            'pkg:generic/Example%20Org/my%20app@2.11?belongsto=RELEASE', 'READ', 'RELEASE', undefined],
        ['the attachment of the release over the one stated', 'pkg:golang/example.com/tool@v1?belongsTo=SCE', { version: 'v1' },
            'pkg:generic/example.com/tool@v1?belongsto=RELEASE', 'READ', 'SBOM', 'golang'],
        ['every qualifier of the release beside a stated one', 'pkg:golang/example.com/tool@v1?arch=arm64#cmd/tool',
            { belongsTo: 'DELIVERABLE', hash: 'sha256:ab12', tldOnly: true, structure: 'HIERARCHICAL' },
            'pkg:generic/example.com/tool@v1.2?arch=arm64&belongsto=DELIVERABLE&hash=sha256%3Aab12&structure=hierarchical&tldonly=true',
            'READ', 'SBOM', 'golang'],
        ['a stated attachment when the release has none', 'pkg:golang/example.com/tool@v1?belongsTo=SCE', { belongsTo: '' },
            'pkg:generic/example.com/tool@v1.2?belongsto=SCE', 'READ', 'SBOM', 'golang'],
        ['no purl', 'NOASSERTION', {}, 'pkg:generic/Example%20Org/my%20app@v1.2?belongsto=RELEASE', 'READ', 'RELEASE', undefined],
        ['a purl without a name', 'pkg:npm/', {}, 'pkg:generic/Example%20Org/my%20app@v1.2?belongsto=RELEASE', 'READ', 'RELEASE', undefined],
        ['a number', 5, {}, 'pkg:generic/Example%20Org/my%20app@v1.2?belongsto=RELEASE', 'READ', 'RELEASE', undefined],
        ['a qualifier that is not one', 'pkg:golang/a/b@v1?bad key=1', {},
            'pkg:generic/Example%20Org/my%20app@v1.2?belongsto=RELEASE', 'READ', 'RELEASE', undefined],
        ['a long purl', `pkg:golang/${LONG_NAMESPACE}/b@v1`, { version: 'v1' },
            'pkg:generic/Example%20Org/my%20app@v1?belongsto=RELEASE', 'READ', 'RELEASE', undefined],
        ['characters outside ASCII and a control character', 'pkg:golang/a\u0001b/c\u00e9@v1', { version: 'v1' },
            'pkg:generic/a%01b/c%C3%A9@v1?belongsto=RELEASE', 'READ', 'SBOM', 'golang'],
        ['names of built-in properties', 'pkg:golang/__proto__/constructor@v1', { version: 'v1' },
            'pkg:generic/__proto__/constructor@v1?belongsto=RELEASE', 'READ', 'SBOM', 'golang']
    ];

    it.each(GENERIC)('for %s', (_what, purl, overrides, expected, refusedAt, source, statedType) => {
        const got = establishPurl(purl as any, options(overrides));

        expect(got).toBe(expected);
        const { group, name, version } = options(overrides);
        expect(warn.mock.calls.map((c: any[]) => c[0])).toEqual([{ refusedAt, source, statedType, group, name, version }]);
        // built again from its own result, as for a stored document
        expect(establishPurl(got, options(overrides))).toBe(expected);
        expect(warn).toHaveBeenCalledTimes(1);
    });

    it('reads a purl of 1,024 characters for its names, and none of 1,025', () => {
        const purl = (length: number) => {
            const rest = 'pkg:golang//tool@v1'.length;
            return `pkg:golang/${'n'.repeat(length - rest)}/tool@v1`;
        };
        expect(purl(1024)).toHaveLength(1024);
        expect(establishPurl(purl(1024), options())).toBe(`pkg:generic/${'n'.repeat(1005)}/tool@v1.2?belongsto=RELEASE`);
        expect(establishPurl(purl(1025), options())).toBe('pkg:generic/Example%20Org/my%20app@v1.2?belongsto=RELEASE');
    });

    it('takes time linear in the length of the purl', () => {
        expect(establishPurl(`pkg:golang/${'n'.repeat(1000000)}/tool@v1`, options()))
            .toBe('pkg:generic/Example%20Org/my%20app@v1.2?belongsto=RELEASE');
    }, 2000);

    it.each([
        ['a qualifier', 'pkg:golang/example.com/tool@v1?repository_url=https://user:s3cret@host.example/x', ['user', 's3cret', 'host.example']],
        ['the namespace', 'pkg:golang/ci:TOKEN@github.com/org/tool@v1', ['ci:', 'ci%3A', 'TOKEN', 'github.com']]
    ])('logs the release and nothing of %s', (_what, purl, texts) => {
        establishPurl(purl, options());

        expect(warn).toHaveBeenCalledTimes(1);
        const line = JSON.stringify(warn.mock.calls[0]);
        for (const text of [...texts, 'pkg:']) expect(line).not.toContain(text);
        expect(warn.mock.calls[0][0]).toMatchObject({ group: 'Example Org', name: 'my app', version: 'v1.2' });
    });

    it('cuts the fields of the release in the log to 128 characters', () => {
        establishPurl('pkg:golang/a/b@v1', options({ group: 'g'.repeat(300), name: 'n'.repeat(300), version: 'v'.repeat(300) }));

        expect(warn.mock.calls[0][0]).toMatchObject({ group: 'g'.repeat(128), name: 'n'.repeat(128), version: 'v'.repeat(128) });
    });
});

describe('establishPurl keeps the type and the text of a purl that can be built', () => {
    it.each([
        [undefined, {}, 'pkg:generic/Example%20Org/my%20app@v1.2?belongsto=RELEASE'],
        ['', {}, 'pkg:generic/Example%20Org/my%20app@v1.2?belongsto=RELEASE'],
        ['pkg:golang/example.com/tool@v1.2.0', { version: 'v1.2.0' }, 'pkg:golang/example.com/tool@v1.2.0?belongsto=RELEASE'],
        ['pkg:golang/example.com/app@v1.2.0', { version: 'v1.2.0' }, 'pkg:golang/example.com/my%20app@v1.2.0?belongsto=RELEASE'],
        ['pkg:golang/example.com/tool@v1.2.0', { version: '1.2' }, 'pkg:golang/example.com/tool@1.2?belongsto=RELEASE'],
        ['pkg:swift/github.com/a/B@5.4.3', {}, 'pkg:swift/github.com/a/B@v1.2?belongsto=RELEASE'],
        ['pkg:cran/A3@1.0.0', {}, 'pkg:cran/Example%20Org/A3@v1.2?belongsto=RELEASE'],
        ['pkg:oci/Img@sha256:ab?repository_url=docker.io/x', { belongsTo: 'DELIVERABLE', hash: 'sha256:ab12' },
            'pkg:oci/img@v1.2?belongsto=DELIVERABLE&hash=sha256%3Aab12&repository_url=docker.io%2Fx'],
        ['pkg:conan/zlib@1.3', {}, 'pkg:conan/Example%20Org/zlib@v1.2?belongsto=RELEASE'],
        ['pkg:maven/org.apache/commons-io@2.11?type=jar', {}, 'pkg:maven/org.apache/commons-io@v1.2?belongsto=RELEASE&type=jar'],
        ['pkg:pub/Foo-Bar@1.0', { version: '1.0' }, 'pkg:pub/Example%20Org/foo_bar@1.0?belongsto=RELEASE'],
        ['pkg:npm/%40Scope/left-pad@1.3.0', { tldOnly: true }, 'pkg:npm/%40scope/left-pad@v1.2?belongsto=RELEASE&tldonly=true'],
        ['pkg:pypi/Foo_Bar@1.0', { belongsTo: '' }, 'pkg:pypi/example%20org/foo-bar@v1.2'],
        ['pkg:deb/debian/curl@7.50.3-1?arch=i386&distro=jessie', {}, 'pkg:deb/debian/curl@v1.2?arch=i386&belongsto=RELEASE&distro=jessie'],
        ['pkg:container/a/b@v1', {}, 'pkg:generic/a/b@v1.2?belongsto=RELEASE'],
        ['pkg:application/a/b@v1', { structure: 'HIERARCHICAL' }, 'pkg:generic/a/b@v1.2?belongsto=RELEASE&structure=hierarchical'],
        ['pkg:generic/a/b@v1?belongsTo=SCE#sub', {}, 'pkg:generic/a/b@v1.2?belongsto=RELEASE']
    ])('%s', (purl, overrides, expected) => {
        expect(establishPurl(purl, options(overrides))).toBe(expected);
        expect(warn).not.toHaveBeenCalled();
    });

    it('returns the purl the caller passes, also one that breaks the rule of its type', () => {
        const purl = 'pkg:golang/example.com/tool@v1';
        expect(establishPurl('NOASSERTION', options({ purl }))).toBe(purl);
        expect(warn).not.toHaveBeenCalled();
    });

    it.each(['name', 'version', 'group'])('refuses a release without a %s', (field) => {
        expect(() => establishPurl('pkg:golang/example.com/tool@v1', options({ [field]: undefined })))
            .toThrow('Missing required fields for PURL generation');
    });

    it.each([undefined, 'NOASSERTION'])('refuses a release whose name is blank, with the purl %s', (purl) => {
        let error: any;
        try { establishPurl(purl, options({ name: ' ' })); } catch (e) { error = e; }
        expect(error).toBeInstanceOf(BomValidationError);
        expect(error.message).toBe('Invalid purl: "name" is a required component');
        expect(error.details).toEqual({
            field: 'purl', constraint: 'must be a valid Package URL',
            value: { type: 'generic', namespace: 'Example Org', name: ' ', version: 'v1.2' }
        });
        expect(warn).not.toHaveBeenCalled();
    });
});

describe('a document whose product is written as generic', () => {
    const PURL = 'pkg:golang/example.com/tool@v1.2.0';
    const generic = (attachment: string) => `pkg:generic/example.com/tool@v1.2?belongsto=${attachment}`;
    const augmented = (belongsTo: string) => augmentBomWithComponentContext(upload(PURL), options({ belongsTo }));

    it('has the purl on the root, its bom-ref and its dependencies entry', () => {
        const bom = augmented('RELEASE');

        expect(bom.metadata.component).toMatchObject({
            type: 'application', purl: generic('RELEASE'), 'bom-ref': generic('RELEASE'), group: 'Example Org', name: 'my app', version: 'v1.2'
        });
        expect(bom.dependencies).toEqual([{ ref: generic('RELEASE'), dependsOn: ['lib'] }, { ref: 'lib', dependsOn: [] }]);
        expect(bom.components).toEqual(upload(PURL).components);
    });

    it('lists the root under that purl', () => {
        const parsed = parseBom(augmented('RELEASE'));

        expect(parsed.components.map((c) => [c.canonicalPurl, c.isRoot])).toEqual(
            [['pkg:generic/example.com/tool@v1.2', true], ['pkg:npm/lib@1.0.0', false]]);
        expect(parsed.dependencies.map((d) => [d.sourceCanonicalPurl, d.targetCanonicalPurl])).toEqual(
            [['pkg:generic/example.com/tool@v1.2', 'pkg:npm/lib@1.0.0']]);
    });

    it('gets the same root when it is built again from the document as uploaded', () => {
        const stored = options({ serialNumber: 'urn:uuid:00000000-0000-0000-0000-000000000001' });
        const first = augmentBomForStorage(upload(PURL), stored).metadata.component;
        const again = augmentBomForStorage(upload(PURL), structuredClone(stored)).metadata.component;

        expect(first.purl).toBe(generic('RELEASE'));
        expect([again.purl, again['bom-ref']]).toEqual([first.purl, first['bom-ref']]);
    });

    const merged = (input: any) => ({
        bomFormat: 'CycloneDX', specVersion: '1.6',
        metadata: { component: { type: 'application', group: 'Example Org', name: 'my app', version: 'v1.2', purl: 'pkg:generic/Example%20Org/my%20app@v1.2', 'bom-ref': 'merged' } },
        components: [input.metadata.component, ...input.components],
        dependencies: [{ ref: 'merged', dependsOn: [input.metadata.component['bom-ref']] }, ...input.dependencies]
    });

    it('is folded into the release it is attached to', () => {
        const input = augmented('RELEASE');
        const folded = foldReleaseRoots(merged(input), [input], options());

        expect(folded.count).toBe(1);
        expect(folded.bom.components.map((c: any) => c['bom-ref'])).toEqual(['lib']);
        expect(folded.bom.dependencies).toContainEqual({ ref: 'merged', dependsOn: ['lib'] });
    });

    it.each(['SCE', 'DELIVERABLE'])('gets the declared license when it is attached to %s', (belongsTo) => {
        const input = augmented(belongsTo);
        const filled = fillAttachedRoots(merged(input), [input], { licenseExpression: 'MIT' } as any, options());

        expect(filled.count).toBe(1);
        expect(filled.bom.components[0]).toMatchObject({ 'bom-ref': generic(belongsTo), licenses: [{ license: { id: 'MIT' } }] });
    });
});
