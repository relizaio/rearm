import { describe, it, expect } from 'vitest';
import { PackageURL } from 'packageurl-js';
import {
	canonicalizePurl,
	extractBomComponents,
	normalizeCpe,
	parseBom,
} from '../../src/services/bom/bomComponentExtractor';

describe('bomComponentExtractor.canonicalizePurl', () => {
	it('preserves distro but strips arch for apk', () => {
		const raw = 'pkg:apk/alpine/alpine-baselayout-data@3.6.5-r0?arch=x86_64&distro=alpine-3.20.5';
		expect(canonicalizePurl(raw)).toBe(
			'pkg:apk/alpine/alpine-baselayout-data@3.6.5-r0?distro=alpine-3.20.5');
	});

	it('preserves distro but strips arch for deb', () => {
		const raw = 'pkg:deb/debian/curl@7.50.3-1?arch=i386&distro=debian-9';
		expect(canonicalizePurl(raw)).toBe('pkg:deb/debian/curl@7.50.3-1?distro=debian-9');
	});

	it('preserves distro and epoch for rpm, strips arch', () => {
		const raw = 'pkg:rpm/fedora/curl@7.50.3-1.fc25?arch=i386&distro=fedora-25&epoch=1';
		expect(canonicalizePurl(raw)).toBe(
			'pkg:rpm/fedora/curl@7.50.3-1.fc25?distro=fedora-25&epoch=1');
	});

	it('canonicalizes an apk purl without distro into its bare form', () => {
		const raw = 'pkg:apk/alpine/openssl@3.5.7-r0?arch=x86_64';
		expect(canonicalizePurl(raw)).toBe('pkg:apk/alpine/openssl@3.5.7-r0');
	});

	it('produces the same canonical regardless of input qualifier order', () => {
		expect(canonicalizePurl('pkg:apk/alpine/openssl@3.5.7-r0?arch=x86_64&distro=alpine-3.24.1'))
			.toBe(canonicalizePurl('pkg:apk/alpine/openssl@3.5.7-r0?distro=alpine-3.24.1&arch=x86_64'));
		const rpmPermutations = [
			'pkg:rpm/fedora/curl@7.50.3-1.fc25?arch=i386&distro=fedora-25&epoch=1',
			'pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=1&arch=i386&distro=fedora-25',
			'pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=1&distro=fedora-25&arch=i386',
			'pkg:rpm/fedora/curl@7.50.3-1.fc25?distro=fedora-25&epoch=1&arch=i386',
		].map(canonicalizePurl);
		expect(new Set(rpmPermutations).size).toBe(1);
		expect(rpmPermutations[0]).toBe('pkg:rpm/fedora/curl@7.50.3-1.fc25?distro=fedora-25&epoch=1');
	});

	it('strips subpath from a purl', () => {
		const raw = 'pkg:golang/github.com/foo/bar@v1.2.3?go-version=1.22#pkg/util';
		expect(canonicalizePurl(raw)).toBe('pkg:golang/github.com/foo/bar@v1.2.3');
	});

	it('returns null for an empty/missing purl', () => {
		expect(canonicalizePurl(undefined)).toBeNull();
		expect(canonicalizePurl('')).toBeNull();
		expect(canonicalizePurl(null)).toBeNull();
	});

	it('returns null for an unparseable purl', () => {
		expect(canonicalizePurl('not-a-purl')).toBeNull();
	});

	it('canonicalizes a purl without qualifiers into itself', () => {
		const raw = 'pkg:npm/foo@1.0.0';
		expect(canonicalizePurl(raw)).toBe('pkg:npm/foo@1.0.0');
	});

	it('preserves the required uuid qualifier for julia', () => {
		const raw = 'pkg:julia/Dates@1.9.0?uuid=ade2ca70-3b73-5b8e-9b35-2c0d1c0e1f2a&os=linux';
		expect(canonicalizePurl(raw)).toBe(
			'pkg:julia/Dates@1.9.0?uuid=ade2ca70-3b73-5b8e-9b35-2c0d1c0e1f2a');
	});

	it('preserves the required tag_id qualifier for swid', () => {
		const raw = 'pkg:swid/Acme/Enterprise%20Server@1.0.0?tag_id=75b8c285-fa7b-485b-b199-4745e3004d0d&arch=x64';
		expect(canonicalizePurl(raw)).toBe(
			'pkg:swid/Acme/Enterprise%20Server@1.0.0?tag_id=75b8c285-fa7b-485b-b199-4745e3004d0d');
	});

	it('preserves repository_url for oci and strips other qualifiers', () => {
		const raw = 'pkg:oci/myapp@sha256%3Aabc?repository_url=ghcr.io%2Facme%2Fmyapp&tag=latest';
		expect(canonicalizePurl(raw)).toBe(
			'pkg:oci/myapp@sha256:abc?repository_url=ghcr.io%2Facme%2Fmyapp');
	});

	it('still strips qualifiers for types without a required qualifier', () => {
		const raw = 'pkg:npm/foo@1.0.0?arch=any&os=linux';
		expect(canonicalizePurl(raw)).toBe('pkg:npm/foo@1.0.0');
	});
});

describe('bomComponentExtractor.parseBom', () => {
	it('returns empty arrays when bom is missing or typeless', () => {
		expect(parseBom(null)).toEqual({ components: [], dependencies: [] });
		expect(parseBom({})).toEqual({ components: [], dependencies: [] });
	});

	it('extracts canonical + full purls for every component with a purl', () => {
		const bom = {
			components: [
				{ type: 'library', name: 'foo', version: '1.0', purl: 'pkg:npm/foo@1.0?arch=any' },
				{ type: 'library', name: 'bar', version: '2.0', purl: 'pkg:npm/bar@2.0' },
			],
		};
		const got = parseBom(bom);
		expect(got.dependencies).toEqual([]);
		expect(got.components).toHaveLength(2);
		expect(got.components[0]).toMatchObject({
			canonicalPurl: 'pkg:npm/foo@1.0',
			fullPurl: 'pkg:npm/foo@1.0?arch=any',
			type: 'npm',
			name: 'foo',
			version: '1.0',
			isRoot: false,
		});
	});

	it('captures cpe and passes licenses through in exact CycloneDX shape', () => {
		const bom = {
			components: [
				{
					purl: 'pkg:npm/withmeta@1.0',
					cpe: 'cpe:2.3:a:vendor:withmeta:1.0:*:*:*:*:*:*:*',
					licenses: [
						{ license: { id: 'MIT' } },
						{ license: { name: 'Custom License' } },
						{ expression: '(Apache-2.0 OR MIT)' },
					],
				},
				{ purl: 'pkg:npm/bare@1.0' },
				{ purl: 'pkg:npm/garbage@1.0', licenses: ['not-an-object', null] },
			],
		};
		const got = parseBom(bom);
		const withMeta = got.components.find((c) => c.canonicalPurl === 'pkg:npm/withmeta@1.0');
		expect(withMeta?.cpe).toBe('cpe:2.3:a:vendor:withmeta:1.0:*:*:*:*:*:*:*');
		// structural passthrough — id/name/expression distinction preserved
		expect(withMeta?.licenses).toEqual([
			{ license: { id: 'MIT' } },
			{ license: { name: 'Custom License' } },
			{ expression: '(Apache-2.0 OR MIT)' },
		]);
		const bare = got.components.find((c) => c.canonicalPurl === 'pkg:npm/bare@1.0');
		expect(bare?.cpe).toBeNull();
		expect(bare?.licenses).toEqual([]);
		// non-object entries are dropped
		const garbage = got.components.find((c) => c.canonicalPurl === 'pkg:npm/garbage@1.0');
		expect(garbage?.licenses).toEqual([]);
	});

	it('carries cpe/licenses (structural) onto the synthesised root node', () => {
		const bom = {
			metadata: {
				component: {
					purl: 'pkg:oci/myapp@1.0.0',
					cpe: 'cpe:2.3:a:acme:myapp:1.0.0:*:*:*:*:*:*:*',
					licenses: [{ license: { id: 'Apache-2.0' } }],
				},
			},
		};
		const root = parseBom(bom).components.find((c) => c.isRoot);
		expect(root?.cpe).toBe('cpe:2.3:a:acme:myapp:1.0.0:*:*:*:*:*:*:*');
		expect(root?.licenses).toEqual([{ license: { id: 'Apache-2.0' } }]);
	});

	it('drops components without a purl but keeps the rest', () => {
		const bom = {
			components: [
				{ name: 'no-purl', version: '1.0' },
				{ name: 'has-purl', version: '1.0', purl: 'pkg:npm/has-purl@1.0' },
			],
		};
		const got = parseBom(bom);
		expect(got.components).toHaveLength(1);
		expect(got.components[0].canonicalPurl).toBe('pkg:npm/has-purl@1.0');
	});

	it('emits a CPE-canonical component when it has a cpe but no purl', () => {
		const bom = {
			components: [
				{
					type: 'application',
					name: 'openssl',
					version: '1.0.1',
					cpe: 'cpe:2.3:a:openssl:openssl:1.0.1:*:*:*:*:*:*:*',
				},
			],
		};
		const got = parseBom(bom);
		expect(got.components).toHaveLength(1);
		expect(got.components[0]).toMatchObject({
			canonicalPurl: 'cpe:2.3:a:openssl:openssl:1.0.1:*:*:*:*:*:*:*',
			fullPurl: 'cpe:2.3:a:openssl:openssl:1.0.1:*:*:*:*:*:*:*',
			cpe: 'cpe:2.3:a:openssl:openssl:1.0.1:*:*:*:*:*:*:*',
			name: 'openssl',
			version: '1.0.1',
			isRoot: false,
		});
	});

	it('still drops a component with neither purl nor cpe', () => {
		const bom = { components: [{ name: 'device-only', version: '1.0' }] };
		expect(parseBom(bom).components).toHaveLength(0);
	});

	it('prefers purl over cpe when a component has both', () => {
		const bom = {
			components: [
				{ purl: 'pkg:npm/foo@1.0', cpe: 'cpe:2.3:a:vendor:foo:1.0:*:*:*:*:*:*:*' },
			],
		};
		const got = parseBom(bom);
		expect(got.components).toHaveLength(1);
		expect(got.components[0].canonicalPurl).toBe('pkg:npm/foo@1.0');
		expect(got.components[0].cpe).toBe('cpe:2.3:a:vendor:foo:1.0:*:*:*:*:*:*:*');
	});

	it('de-duplicates identical (canonical, full) pairs', () => {
		const bom = {
			components: [
				{ purl: 'pkg:npm/foo@1.0?arch=any' },
				{ purl: 'pkg:npm/foo@1.0?arch=any' },
			],
		};
		expect(parseBom(bom).components).toHaveLength(1);
	});

	it('synthesises a first-class root node from metadata.component when it has a purl', () => {
		const bom = {
			metadata: {
				component: {
					'bom-ref': 'root-ref',
					purl: 'pkg:oci/myapp@1.0.0?digest=sha256%3Aabc',
					name: 'myapp',
					version: '1.0.0',
				},
			},
			components: [
				{ 'bom-ref': 'c-1', purl: 'pkg:npm/foo@1.0' },
			],
		};
		const got = parseBom(bom);
		expect(got.components).toHaveLength(2);
		const root = got.components.find((c) => c.isRoot);
		expect(root).toBeTruthy();
		expect(root?.canonicalPurl).toBe('pkg:oci/myapp@1.0.0');
		expect(root?.fullPurl).toBe('pkg:oci/myapp@1.0.0?digest=sha256%3Aabc');
	});

	it('skips the root when metadata.component has no purl', () => {
		const bom = {
			metadata: { component: { 'bom-ref': 'root-ref', name: 'myapp' } },
			components: [{ 'bom-ref': 'c-1', purl: 'pkg:npm/foo@1.0' }],
		};
		const got = parseBom(bom);
		expect(got.components).toHaveLength(1);
		expect(got.components[0].isRoot).toBe(false);
	});

	it('resolves dependency refs through bom-ref and records edges', () => {
		const bom = {
			metadata: {
				component: {
					'bom-ref': 'root-ref',
					purl: 'pkg:oci/myapp@1.0.0',
				},
			},
			components: [
				{ 'bom-ref': 'c-1', purl: 'pkg:npm/foo@1.0?arch=x64' },
				{ 'bom-ref': 'c-2', purl: 'pkg:npm/bar@2.0' },
			],
			dependencies: [
				{ ref: 'root-ref', dependsOn: ['c-1'] },
				{ ref: 'c-1', dependsOn: ['c-2'] },
			],
		};
		const got = parseBom(bom);
		expect(got.dependencies).toHaveLength(2);
		const rootEdge = got.dependencies.find(
			(d) => d.sourceCanonicalPurl === 'pkg:oci/myapp@1.0.0'
		);
		expect(rootEdge).toMatchObject({
			targetCanonicalPurl: 'pkg:npm/foo@1.0',
			sourceFullPurl: 'pkg:oci/myapp@1.0.0',
			targetFullPurl: 'pkg:npm/foo@1.0?arch=x64',
			relationshipType: 'DEPENDS_ON',
		});
	});

	it('resolves deps when refs are the purls themselves (no separate bom-ref)', () => {
		const bom = {
			components: [
				{ 'bom-ref': 'pkg:npm/foo@1.0', purl: 'pkg:npm/foo@1.0' },
				{ 'bom-ref': 'pkg:npm/bar@2.0', purl: 'pkg:npm/bar@2.0' },
			],
			dependencies: [{ ref: 'pkg:npm/foo@1.0', dependsOn: ['pkg:npm/bar@2.0'] }],
		};
		const got = parseBom(bom);
		expect(got.dependencies).toHaveLength(1);
		expect(got.dependencies[0]).toMatchObject({
			sourceCanonicalPurl: 'pkg:npm/foo@1.0',
			targetCanonicalPurl: 'pkg:npm/bar@2.0',
		});
	});

	it('drops edges whose source or target is unresolvable (no purl, orphan ref)', () => {
		const bom = {
			components: [
				// foo has a purl and a bom-ref.
				{ 'bom-ref': 'c-foo', purl: 'pkg:npm/foo@1.0' },
				// bar has a bom-ref but no purl — must not be resolvable as an edge endpoint.
				{ 'bom-ref': 'c-bar', name: 'bar-with-no-purl' },
			],
			dependencies: [
				// foo → bar (bar unresolvable; drop)
				{ ref: 'c-foo', dependsOn: ['c-bar'] },
				// bar → foo (bar unresolvable as source; drop)
				{ ref: 'c-bar', dependsOn: ['c-foo'] },
				// foo → orphan (orphan unknown; drop)
				{ ref: 'c-foo', dependsOn: ['c-ghost'] },
			],
		};
		expect(parseBom(bom).dependencies).toEqual([]);
	});

	it('honours dependency.type when present and uppercases it', () => {
		const bom = {
			components: [
				{ 'bom-ref': 'a', purl: 'pkg:npm/a@1' },
				{ 'bom-ref': 'b', purl: 'pkg:npm/b@1' },
			],
			dependencies: [{ ref: 'a', dependsOn: ['b'], type: 'provides' }],
		};
		expect(parseBom(bom).dependencies[0].relationshipType).toBe('PROVIDES');
	});

	it('de-duplicates identical edges', () => {
		const bom = {
			components: [
				{ 'bom-ref': 'a', purl: 'pkg:npm/a@1' },
				{ 'bom-ref': 'b', purl: 'pkg:npm/b@1' },
			],
			dependencies: [
				{ ref: 'a', dependsOn: ['b', 'b'] },
				{ ref: 'a', dependsOn: ['b'] },
			],
		};
		expect(parseBom(bom).dependencies).toHaveLength(1);
	});
});

const CLEAN = 'cpe:2.3:a:openssl:openssl:1.0.1:*:*:*:*:*:*:*';

describe('bomComponentExtractor.normalizeCpe', () => {
	it.each([
		['a space before', ' ' + CLEAN],
		['a space after', CLEAN + ' '],
		['a tab before', '\t' + CLEAN],
		['a line feed after', CLEAN + '\n'],
		['CR LF at both ends', '\r\n' + CLEAN + '\r\n'],
		['U+00A0 before', '\u00a0' + CLEAN],
		['U+00A0 after', CLEAN + '\u00a0'],
		['U+FEFF before', '\ufeff' + CLEAN],
		['U+200B before', '\u200b' + CLEAN],
		['U+0000 before', '\u0000' + CLEAN],
		['U+0001 after', CLEAN + '\u0001'],
		['U+0085 after', CLEAN + '\u0085'],
	])('removes %s', (_what, value) => {
		expect(normalizeCpe(value)).toBe(CLEAN);
	});

	it('removes exactly the 89 code units of the set, at either end', () => {
		// The ranges are written here again on purpose, not taken from the code.
		const ranges = [
			[0x0000, 0x0020], [0x007f, 0x00a0], [0x1680, 0x1680], [0x2000, 0x200d], [0x2028, 0x2029],
			[0x202f, 0x202f], [0x205f, 0x205f], [0x2060, 0x2060], [0x3000, 0x3000], [0xfeff, 0xfeff],
		];
		const removed = new Set<number>();
		for (const [first, last] of ranges) {
			for (let unit = first; unit <= last; unit++) removed.add(unit);
		}
		expect(removed.size).toBe(89);

		const wrong: string[] = [];
		for (let unit = 0; unit <= 0xffff; unit++) {
			const c = String.fromCharCode(unit);
			for (const value of [c + CLEAN, CLEAN + c]) {
				const expected = removed.has(unit) ? CLEAN : value;
				if (normalizeCpe(value) !== expected) wrong.push(unit.toString(16));
			}
		}
		expect(wrong).toEqual([]);
	});

	it('gives null for what is not a string and for the empty string', () => {
		for (const value of [42, null, undefined, {}, [], [CLEAN], '']) {
			expect(normalizeCpe(value)).toBeNull();
		}
	});

	it('takes time linear in the length of the value', () => {
		// Compared with === here: a failure would otherwise print a diff of two million characters.
		const inside = 'cpe:' + ' '.repeat(2000000) + 'x';
		expect(normalizeCpe(inside) === inside).toBe(true);
		expect(normalizeCpe(' '.repeat(2000000) + CLEAN) === CLEAN).toBe(true);
	}, 2000);
});

describe('bomComponentExtractor.parseBom, CPE values with characters around them', () => {
	it.each([
		['a space before', ' ' + CLEAN],
		['a line feed after', CLEAN + '\n'],
		['a tab before and a space after', '\t' + CLEAN + ' '],
	])('keys a component without a purl by the normalized CPE: %s', (_what, cpe) => {
		const got = parseBom({ components: [{ type: 'library', name: 'openssl', cpe }] });
		expect(got.components).toHaveLength(1);
		expect(got.components[0]).toMatchObject({ canonicalPurl: CLEAN, fullPurl: CLEAN, cpe: CLEAN });
	});

	it.each([
		['white space', ' \t\n'],
		['a no-break space', '\u00a0'],
	])('reads a CPE of only %s as absent', (_what, cpe) => {
		const got = parseBom({
			components: [{ name: 'openssl', cpe }, { purl: 'pkg:npm/foo@1.0' }],
		});
		expect(got.components.map((c) => c.canonicalPurl)).toEqual(['pkg:npm/foo@1.0']);
	});

	it.each([
		['a space before', ' ' + CLEAN, CLEAN],
		['a line feed after', CLEAN + '\n', CLEAN],
		['white space only', '  ', null],
		['a value that is not a string', 42, null],
	])('normalizes the CPE beside a purl and keeps the component: %s', (_what, cpe, expected) => {
		const got = parseBom({ components: [{ purl: 'pkg:npm/foo@1.0?arch=any', cpe }] });
		expect(got.components).toHaveLength(1);
		expect(got.components[0]).toMatchObject({
			canonicalPurl: 'pkg:npm/foo@1.0',
			fullPurl: 'pkg:npm/foo@1.0?arch=any',
		});
		expect(got.components[0].cpe).toBe(expected);
	});

	it('makes one component of two whose CPEs are equal once normalized, and keeps the edges of both', () => {
		const licenses = [{ license: { id: 'OpenSSL' } }];
		const got = parseBom({
			components: [
				{ 'bom-ref': 'r1', cpe: ' ' + CLEAN, licenses },
				{ 'bom-ref': 'r2', cpe: CLEAN },
				{ 'bom-ref': 'r3', purl: 'pkg:npm/foo@1.0' },
			],
			dependencies: [
				{ ref: 'r3', dependsOn: ['r1', 'r2'] },
				{ ref: 'r2', dependsOn: ['r3'] },
			],
		});
		expect(got.components.map((c) => c.canonicalPurl)).toEqual([CLEAN, 'pkg:npm/foo@1.0']);
		expect(got.components[0].licenses).toEqual(licenses);
		expect(got.dependencies.map((d) => [d.sourceCanonicalPurl, d.targetCanonicalPurl])).toEqual([
			['pkg:npm/foo@1.0', CLEAN],
			[CLEAN, 'pkg:npm/foo@1.0'],
		]);
	});

	it('gives two components of one package the same CPE when they spell it differently', () => {
		const got = parseBom({
			components: [
				{ purl: 'pkg:npm/foo@1.0?arch=a', cpe: ' ' + CLEAN },
				{ purl: 'pkg:npm/foo@1.0?arch=b', cpe: CLEAN },
			],
		});
		expect(got.components.map((c) => [c.canonicalPurl, c.cpe])).toEqual([
			['pkg:npm/foo@1.0', CLEAN],
			['pkg:npm/foo@1.0', CLEAN],
		]);
	});

	it.each([
		['a CPE 2.3', CLEAN],
		['a CPE 2.2', 'cpe:/a:openssl:openssl:1.0.1'],
		['a space inside', 'cpe:2.3:a:open ssl:openssl:1.0.1:*:*:*:*:*:*:*'],
		['a prefix in capitals', 'CPE:2.3:a:b:c'],
		['a left-to-right mark before', '\u200e' + CLEAN],
	])('passes on unchanged: %s', (_what, cpe) => {
		const got = parseBom({ components: [{ cpe }, { purl: 'pkg:npm/foo@1.0', cpe }] });
		expect(got.components.map((c) => [c.canonicalPurl, c.fullPurl, c.cpe])).toEqual([
			[cpe, cpe, cpe],
			['pkg:npm/foo@1.0', 'pkg:npm/foo@1.0', cpe],
		]);
	});

	it('normalizes the CPE of a root without a purl', () => {
		const got = parseBom({ metadata: { component: { name: 'myapp', cpe: ' ' + CLEAN } } });
		expect(got.components).toHaveLength(1);
		expect(got.components[0]).toMatchObject({ canonicalPurl: CLEAN, cpe: CLEAN, isRoot: true });
	});
});

describe('bomComponentExtractor.parseBom, purl values that need normalizing', () => {
	const KEY = /^unreadable:[0-9a-f]{64}$/;
	const lib = (o: object) => ({ type: 'library', ...o });
	const keysOf = (...components: object[]) => parseBom({ components }).components.map((c) => c.canonicalPurl);

	// Each is stated with a CPE of the plain form, and with none.
	const UNREADABLE_PURLS: [string, string][] = [
		['a blank', ' '],
		['a tab and a line feed', '\t\n'],
		['a no-break space', '\u00a0'],
		['no name', 'pkg:npm/'],
		['a placeholder', 'NOASSERTION'],
		['a broken escape', 'pkg:npm/left@1.0%'],
		['a Maven purl without a group', 'pkg:maven/commons-io@2.11'],
	];

	it.each(UNREADABLE_PURLS)('takes a component by its CPE: %s', (_what, purl) => {
		const got = parseBom({
			components: [lib({ group: 'org', name: 'openssl', version: '1.0.1', purl, cpe: ' ' + CLEAN })],
		});
		expect(got.components).toEqual([{
			canonicalPurl: CLEAN, fullPurl: CLEAN, type: 'library', group: 'org', name: 'openssl', version: '1.0.1',
			isRoot: false, cpe: CLEAN, licenses: [],
		}]);
	});

	it.each(UNREADABLE_PURLS)('keeps a component whose CPE is not of the plain form, or absent: %s', (_what, purl) => {
		const licenses = [{ license: { id: 'OpenSSL' } }];
		for (const cpe of ['cpe:2.3:a:vendor', 'n/a', 'cpe:2.3:a:vendor:prod?uct:1.0:*:*:*:*:*:*:*', undefined]) {
			const got = parseBom({
				components: [lib({ group: 'org', name: 'openssl', version: '1.0.1', purl, cpe, licenses })],
			}).components;
			if (purl.trim() === '' && cpe === undefined) {
				expect(got).toEqual([]);
				continue;
			}
			expect(got).toHaveLength(1);
			expect(got[0].canonicalPurl).toMatch(KEY);
			expect(got[0]).toEqual({
				canonicalPurl: got[0].canonicalPurl, fullPurl: got[0].canonicalPurl, type: 'library', group: 'org',
				name: 'openssl', version: '1.0.1', isRoot: false, cpe: null, licenses,
			});
		}
	});

	it('applies the rule to the product, and keeps the edges of the components', () => {
		const got = parseBom({
			metadata: { component: { 'bom-ref': 'root', type: 'application', name: 'myapp', purl: ' ', cpe: CLEAN } },
			components: [
				{ 'bom-ref': 'a', purl: 'pkg:npm/foo@1.0' },
				{ 'bom-ref': 'b', name: 'zlib', purl: 'NOASSERTION' },
			],
			dependencies: [
				{ ref: 'root', dependsOn: ['a', 'b'] },
				{ ref: 'a', dependsOn: ['b'] },
			],
		});
		const label = got.components[2].canonicalPurl;
		expect(label).toMatch(KEY);
		expect(got.components.map((c) => [c.canonicalPurl, c.name, c.isRoot])).toEqual([
			[CLEAN, 'myapp', true], ['pkg:npm/foo@1.0', 'foo', false], [label, 'zlib', false],
		]);
		expect(got.dependencies.map((d) => [d.sourceCanonicalPurl, d.targetCanonicalPurl])).toEqual([
			[CLEAN, 'pkg:npm/foo@1.0'], [CLEAN, label], ['pkg:npm/foo@1.0', label],
		]);
	});

	it('keeps a product without a readable purl or a CPE as the product', () => {
		const got = parseBom({ metadata: { component: { name: 'myapp', purl: 'NOASSERTION' } } }).components;
		expect(got).toHaveLength(1);
		expect(got[0]).toMatchObject({ name: 'myapp', isRoot: true });
		expect(got[0].canonicalPurl).toMatch(KEY);
	});

	it('reads a purl without the 89 code units before it and keeps the full value as written', () => {
		const wrong: string[] = [];
		let read = 0;
		for (let unit = 0; unit <= 0xffff; unit++) {
			const c = String.fromCharCode(unit);
			const purl = c + 'pkg:npm/left@1.0';
			const got = parseBom({ components: [{ name: 'left', purl }] }).components;
			const taken = got.length === 1 && got[0].canonicalPurl === 'pkg:npm/left@1.0' && got[0].fullPurl === purl;
			if (taken) read++;
			if (taken !== (normalizeCpe(c) === null)) wrong.push(unit.toString(16));
		}
		expect(wrong).toEqual([]);
		expect(read).toBe(89);
	}, 30000);

	it('gives the clean key for the 52 code units after a purl and keeps the full value as written', () => {
		const ranges = [
			[0x0000, 0x0020], [0x00a0, 0x00a0], [0x1680, 0x1680], [0x2000, 0x200a], [0x2028, 0x2029],
			[0x202f, 0x202f], [0x205f, 0x205f], [0x3000, 0x3000], [0xfeff, 0xfeff],
		];
		let units = 0;
		for (const [first, last] of ranges) {
			for (let unit = first; unit <= last; unit++) {
				units++;
				const purl = 'pkg:npm/left@1.0' + String.fromCharCode(unit);
				const got = parseBom({ components: [{ purl }] }).components;
				expect(got.map((c) => [c.canonicalPurl, c.fullPurl])).toEqual([['pkg:npm/left@1.0', purl]]);
			}
		}
		expect(units).toBe(52);
	});

	it('touches nothing after a purl but what its reader drops there', () => {
		const after = 'pkg:npm/left@1.0\u200b';
		const key = 'pkg:npm/left@1.0%E2%80%8B';
		expect(keysOf({ purl: after }, { purl: '\u200b' + after })).toEqual([key, key]);
	});

	it('leaves an empty purl and a readable purl as they are', () => {
		expect(keysOf({ purl: '', cpe: 'n/a' }, { purl: '', cpe: 'cpe:2.3:a:vendor' }, { purl: '' })).toEqual(
			['n/a', 'cpe:2.3:a:vendor']);
		const got = parseBom({ components: [{ purl: 'pkg:npm/foo@1.0', cpe: 'cpe:2.3:a:vendor' }] }).components;
		expect(got[0]).toMatchObject({ canonicalPurl: 'pkg:npm/foo@1.0', cpe: 'cpe:2.3:a:vendor' });
	});

	const plain = (cpe: string) => {
		const got = parseBom({ components: [lib({ name: 'x', purl: 'NOASSERTION', cpe })] }).components;
		expect(got).toHaveLength(1);
		if (got[0].canonicalPurl === cpe) return true;
		expect(got[0].canonicalPurl).toMatch(KEY);
		return false;
	};

	it.each([
		[CLEAN, true],
		['cpe:/a:openssl:openssl:1.0.1', true],
		['cpe:/a:openssl:openssl', true],
		['cpe:/o:v:p:1:2:3:4', true],
		['cpe:/o:v:p:1:2:3:4:5', false],
		['cpe:2.3:a:vendor', false],
		['cpe:2.3:a:vendor:prod?uct:1.0:*:*:*:*:*:*:*', false],
		['cpe:2.3:a:vendor:prod\ufffduct:1.0:*:*:*:*:*:*:*', false],
		['cpe:2.3:a:vendor:pro\\+duct:1.0:*:*:*:*:*:*:*', true],
		['cpe:2.3:a:vendor:product:1.*:*:*:*:*:*:*:*', false],
		['cpe:2.3:x:vendor:product:1.0:*:*:*:*:*:*:*', false],
		['CPE:2.3:a:vendor:product:1.0:*:*:*:*:*:*:*', false],
		['cpe:/a:vendor', false],
		['cpe:/a:vendor:product:1.0::', false],
		['cpe:/x:vendor:product', false],
		['n/a', false],
		[CLEAN + ':extra', false],
		['cpe:2.3:a:openssl:openssl:1.0.1:*:*:*:*:*:*', false],
		['cpe:2.3:a:openssl::1.0.1:*:*:*:*:*:*:*', false],
		['cpe:2.3:h:vendor:product:-:*:*:*:*:*:*:*', true],
		// vendor and product have to be values
		['cpe:2.3:a:*:*:*:*:*:*:*:*:*:*', false],
		['cpe:2.3:a:*:*:1.0:*:*:*:*:*:*:*', false],
		['cpe:2.3:a:openssl:*:1.0:*:*:*:*:*:*:*', false],
		['cpe:2.3:a:*:openssl:1.0:*:*:*:*:*:*:*', false],
		['cpe:2.3:a:-:openssl:1.0:*:*:*:*:*:*:*', false],
		['cpe:2.3:a:openssl:-:1.0:*:*:*:*:*:*:*', false],
		['cpe:2.3:a:openssl:\\*:1.0:*:*:*:*:*:*:*', false],
		['cpe:/a:-:openssl:1.0', false],
		['cpe:/a:openssl:-:1.0', false],
		['cpe:/a:*:openssl:1.0', false],
		// 255 characters are the most
		['cpe:2.3:a:v:' + 'p'.repeat(225) + ':1.0:*:*:*:*:*:*:*', true],
		['cpe:2.3:a:v:' + 'p'.repeat(226) + ':1.0:*:*:*:*:*:*:*', false],
	])('takes a CPE of the plain form only: %s', (cpe, expected) => {
		if (cpe.includes('ppp')) expect(cpe.length <= 255).toBe(expected);
		expect(plain(cpe)).toBe(expected);
	});

	it('knows the characters a field of the plain form can have', () => {
		const cpe23 = (version: string) => `cpe:2.3:a:vendor:product:${version}:*:*:*:*:*:*:*`;
		const wrong: string[] = [];
		const check = (value: string, expected: boolean) => {
			if (plain(value) !== expected) wrong.push(value);
		};
		for (let unit = 0x21; unit <= 0x7e; unit++) {
			const c = String.fromCharCode(unit);
			const alnum = /[A-Za-z0-9]/.test(c);
			const bare = alnum || '._-'.includes(c);
			check(cpe23(c), bare || c === '*');
			check(cpe23(`a${c}b`), bare);
			check(cpe23('\\' + c), !alnum);
			check(cpe23(`a\\${c}b`), !alnum);
			check(`cpe:/a:vendor:product:${c}`, bare);
			// a colon between two letters makes two fields
			check(`cpe:/a:vendor:product:a${c}b`, bare || c === ':');
			check(`cpe:/a:vendor:product:a\\${c}b`, false);
		}
		expect(wrong).toEqual([]);
	});

	it('takes time linear in the length of the values', () => {
		const long = 'a\\.'.repeat(700000);
		expect(plain(`cpe:2.3:a:vendor:${long}`)).toBe(false);
		expect(keysOf({ name: 'x', purl: '\u200b'.repeat(2000000) + 'pkg:npm/' })).toHaveLength(1);
	}, 2000);

	it('makes the key from type, group, name, version and text in one fixed way', () => {
		expect(keysOf(lib({ name: 'openssl', version: '1.0', purl: 'NOASSERTION' }))).toEqual(
			['unreadable:2b2e546b12df1d2d4683bcf4dbd026c78020887932825817b87981e68821ce27']);
	});

	const OPENSSL = { name: 'openssl', version: '1.0', purl: 'NOASSERTION' };
	it.each<[string, object, object, number]>([
		['another name', lib(OPENSSL), lib({ ...OPENSSL, name: 'zlib' }), 2],
		['another version', lib(OPENSSL), lib({ ...OPENSSL, version: '1.1' }), 2],
		['another group', lib({ ...OPENSSL, group: 'a' }), lib({ ...OPENSSL, group: 'b' }), 2],
		['another type', lib(OPENSSL), { ...OPENSSL, type: 'file' }, 2],
		['the same in everything', lib(OPENSSL), lib(OPENSSL), 1],
		['the same in everything, a purl without a name', lib({ ...OPENSSL, purl: 'pkg:npm/' }),
			lib({ ...OPENSSL, purl: 'pkg:npm/' }), 1],
		['another text', lib(OPENSSL), lib({ ...OPENSSL, purl: 'pkg:npm/' }), 2],
		['another purl type in the text', lib({ ...OPENSSL, purl: 'pkg:pypi/' }), lib({ ...OPENSSL, purl: 'pkg:npm/' }), 2],
		['no name, the same version', lib({ version: '1.0', purl: 'NOASSERTION' }), lib({ version: '1.0', purl: 'NOASSERTION' }), 1],
		['no name and no version', lib({ purl: 'NOASSERTION' }), lib({ purl: 'NOASSERTION' }), 1],
		['a name and none', lib({ version: '1.0', purl: 'NOASSERTION' }), lib(OPENSSL), 2],
		['a name in another letter case', lib({ ...OPENSSL, name: 'OpenSSL' }), lib(OPENSSL), 2],
		['a name with a blank after it', lib({ ...OPENSSL, name: 'openssl ' }), lib(OPENSSL), 2],
		['a text with a blank after it', lib({ ...OPENSSL, purl: 'NOASSERTION ' }), lib(OPENSSL), 1],
		['a text in another letter case', lib({ ...OPENSSL, purl: 'noassertion' }), lib(OPENSSL), 2],
		['a blank purl and the CPE n/a, another name', lib({ ...OPENSSL, purl: ' ', cpe: 'n/a' }),
			lib({ name: 'zlib', version: '1.2', purl: ' ', cpe: 'n/a' }), 2],
		['one CPE that is not plain, another name', lib({ ...OPENSSL, cpe: 'cpe:2.3:a:vendor' }),
			lib({ ...OPENSSL, name: 'zlib', cpe: 'cpe:2.3:a:vendor' }), 2],
		['one plain CPE, another name', lib({ ...OPENSSL, cpe: CLEAN }), lib({ ...OPENSSL, name: 'zlib', cpe: CLEAN }), 1],
		['no purl, one plain CPE, another name', lib({ name: 'libssl', cpe: CLEAN }), lib({ name: 'libcrypto', cpe: CLEAN }), 1],
		['an empty purl and the CPE n/a, another name', lib({ name: 'openssl', purl: '', cpe: 'n/a' }),
			lib({ name: 'zlib', purl: '', cpe: 'n/a' }), 1],
	])('tells two components apart: %s', (_what, a, b, count) => {
		const got = parseBom({ components: [a, b] }).components;
		expect(got).toHaveLength(count);
		if (count === 2) expect(got.map((c) => c.name)).toEqual([a, b].map((c: any) => c.name ?? null));
	});

	it('returns 50 components with one placeholder and different names', () => {
		const names = Array.from({ length: 50 }, (_, i) => `lib${i}`);
		const got = parseBom({ components: names.map((name) => lib({ name, purl: 'NOASSERTION' })) }).components;
		expect(got.map((c) => c.name)).toEqual(names);
		expect(new Set(got.map((c) => c.canonicalPurl)).size).toBe(50);
	});

	it('gives a component one key whatever else its document holds, and takes any text', () => {
		for (const component of [
			lib({ name: 'half \ud800 of a pair', purl: 'NOASSERTION' }),
			lib({ name: 'n'.repeat(1000000), purl: 'NOASSERTION' }),
			lib({ name: 'openssl', purl: 'pkg:npm/\u00e9\u{1f600}%' }),
		]) {
			const [key] = keysOf(component);
			expect(key).toMatch(KEY);
			expect(keysOf({ purl: 'pkg:npm/foo@1.0' }, component)[1]).toBe(key);
		}
		expect(keysOf(lib({ name: '\ud800', purl: 'x' }))).not.toEqual(keysOf(lib({ name: '\ufffd', purl: 'x' })));
	});
});

describe('bomComponentExtractor.parseBom, purls that only the rule of their package type refuses', () => {
	const UNREADABLE = /^unreadable:[0-9a-f]{64}$/;
	const keyOf = (purl: string, fields: object = {}) => {
		const got = parseBom({ components: [{ type: 'library', name: 'x', ...fields, purl }] }).components;
		expect(got).toHaveLength(1);
		return got[0].canonicalPurl;
	};

	// purl, key, namespace, name, version
	const REFUSED_BY_TYPE: [string, string, string | null, string, string | null][] = [
		['pkg:golang/stdlib@v1.18', 'pkg:golang/stdlib@v1.18', null, 'stdlib', 'v1.18'],
		['pkg:golang/github.com/a/b@v1.2', 'pkg:golang/github.com/a/b@v1.2', 'github.com/a', 'b', 'v1.2'],
		['pkg:swift/Alamofire@5.4.3', 'pkg:swift/Alamofire@5.4.3', null, 'Alamofire', '5.4.3'],
		['pkg:swift/github.com/Alamofire/Alamofire', 'pkg:swift/github.com/Alamofire/Alamofire',
			'github.com/Alamofire', 'Alamofire', null],
		['pkg:cran/A3', 'pkg:cran/A3', null, 'A3', null],
		['pkg:oci/library/Nginx@sha256%3Aabc?arch=amd64&repository_url=docker.io/library',
			'pkg:oci/library/nginx@sha256:abc?repository_url=docker.io%2Flibrary', 'library', 'nginx', 'sha256:abc'],
		['pkg:conan/openssl.org/openssl@3.0.3', 'pkg:conan/openssl.org/openssl@3.0.3', 'openssl.org', 'openssl', '3.0.3'],
		['pkg:conan/openssl.org/openssl@3.0.3?channel=stable', 'pkg:conan/openssl.org/openssl@3.0.3',
			'openssl.org', 'openssl', '3.0.3'],
		['pkg:conan/openssl@3.0.3?channel=stable', 'pkg:conan/openssl@3.0.3', null, 'openssl', '3.0.3'],
		['pkg:mlflow/ns/model@1', 'pkg:mlflow/ns/model@1', 'ns', 'model', '1'],
		['pkg:mlflow/ns/Model@1?repository_url=https://adb.databricks.net', 'pkg:mlflow/ns/model@1', 'ns', 'model', '1'],
		['pkg:pub/Foo.Bar-Baz@1.0', 'pkg:pub/foo.bar_baz@1.0', null, 'foo.bar_baz', '1.0'],
	];

	it.each(REFUSED_BY_TYPE)('keeps a component under its purl: %s', (purl, key, group, name, version) => {
		// The key and the fields are those of the purl, also when the component states a CPE that could stand in for it.
		const licenses = [{ license: { id: 'MIT' } }];
		for (const cpe of [undefined, CLEAN]) {
			const got = parseBom({ components: [{ type: 'library', name: 'stated', purl, cpe, licenses }] }).components;
			expect(got).toEqual([{
				canonicalPurl: key, fullPurl: purl, type: /^pkg:([a-z]+)/.exec(purl)![1], group, name, version,
				isRoot: false, cpe: cpe ?? null, licenses,
			}]);
		}
	});

	it('takes such a purl for the product, and keeps the edges', () => {
		const got = parseBom({
			metadata: { component: { 'bom-ref': 'root', name: 'app', purl: 'pkg:golang/example.com/app@v1' } },
			components: [{ 'bom-ref': 'go', name: 'stdlib', purl: 'pkg:golang/stdlib@v1.18' }],
			dependencies: [{ ref: 'root', dependsOn: ['go'] }],
		});
		expect(got.components.map((c) => [c.canonicalPurl, c.isRoot])).toEqual(
			[['pkg:golang/example.com/app@v1', true], ['pkg:golang/stdlib@v1.18', false]]);
		expect(got.dependencies.map((d) => [d.sourceCanonicalPurl, d.targetCanonicalPurl])).toEqual(
			[['pkg:golang/example.com/app@v1', 'pkg:golang/stdlib@v1.18']]);
	});

	it('reads such a purl without the characters before it and after it, and keeps the full value as written', () => {
		for (const [before, after] of [['', ' '], [' ', ''], ['\u200b', ''], ['\u00a0\t', '\n']]) {
			const purl = `${before}pkg:golang/stdlib@v1.18${after}`;
			expect(parseBom({ components: [{ purl }] }).components).toMatchObject(
				[{ canonicalPurl: 'pkg:golang/stdlib@v1.18', fullPurl: purl, name: 'stdlib', version: 'v1.18' }]);
		}
	});

	it.each([
		'pkg:maven/commons-io@2.11', 'pkg:Maven/commons-io@2.11', 'NOASSERTION', 'pkg:npm/', 'pkg:golang/', 'pkg:golang',
		'pkg:golang/stdlib@v1.18%', 'pkg:swift/a@1?1x=y', 'pkg:1golang/stdlib@v1.18', 'golang/stdlib@v1.18',
		'pkg://user:pass@golang/stdlib@v1.18', 'pkg:constructor/a@1?x=y',
	])('does not read a purl that is refused for another reason: %s', (purl) => {
		expect(keyOf(purl)).toMatch(UNREADABLE);
		expect(keyOf(purl, { cpe: CLEAN })).toBe(CLEAN);
	});

	// Written out here on purpose: the keys that were given before purls of the test above were read.
	it.each([
		['pkg:golang/stdlib@v1.18.0', 'pkg:golang/stdlib@v1.18.0'],
		['pkg:golang/stdlib@1.18', 'pkg:golang/stdlib@1.18'],
		['pkg:golang/github.com/Azure/a@v0.0.0-20210101000000-abcdefabcdef?type=module#cmd',
			'pkg:golang/github.com/Azure/a@v0.0.0-20210101000000-abcdefabcdef'],
		['pkg:swift/github.com/Alamofire/Alamofire@5.4.3', 'pkg:swift/github.com/Alamofire/Alamofire@5.4.3'],
		['pkg:cran/A3@1.0.0', 'pkg:cran/A3@1.0.0'],
		['pkg:oci/Nginx@sha256:abc?repository_url=docker.io/library/nginx&tag=1',
			'pkg:oci/nginx@sha256:abc?repository_url=docker.io%2Flibrary%2Fnginx'],
		['pkg:conan/openssl@3.0.3', 'pkg:conan/openssl@3.0.3'],
		['pkg:conan/openssl@3.0.3?user=a', 'pkg:conan/openssl@3.0.3'],
		['pkg:maven/org.apache.commons/commons-io@2.11?type=jar', 'pkg:maven/org.apache.commons/commons-io@2.11'],
		['pkg:mlflow/Model@1', 'pkg:mlflow/Model@1'],
		['pkg:mlflow/Model@1?repository_url=https://adb.databricks.net', 'pkg:mlflow/model@1'],
		['pkg:pub/Foo-Bar@1.0', 'pkg:pub/foo_bar@1.0'],
		['pkg:npm/@Angular/Core@16.0.0', 'pkg:npm/%40angular/core@16.0.0'],
		['pkg:npm/%40angular/core@16.0.0?vcs_url=x', 'pkg:npm/%40angular/core@16.0.0'],
		['pkg:pypi/Foo_Bar@1.0', 'pkg:pypi/foo-bar@1.0'],
		['pkg:hex/Acme/Foo@1.0', 'pkg:hex/acme/foo@1.0'],
		['pkg:nuget/Newtonsoft.Json@13.0.1', 'pkg:nuget/Newtonsoft.Json@13.0.1'],
		['pkg:cargo/rand@0.8.5%2Bx', 'pkg:cargo/rand@0.8.5+x'],
		['pkg:gem/ruby-advisory-db-check@0.12.4', 'pkg:gem/ruby-advisory-db-check@0.12.4'],
		['pkg:composer/Laravel/Framework@10.0', 'pkg:composer/laravel/framework@10.0'],
		['pkg:github/Package-URL/Purl-Spec@244fd47e07d1004#x', 'pkg:github/package-url/purl-spec@244fd47e07d1004'],
		['pkg:huggingface/a/B@ABC', 'pkg:huggingface/a/B@abc'],
		['pkg:deb/Debian/curl@7.50.3-1?arch=i386&distro=jessie', 'pkg:deb/debian/curl@7.50.3-1?distro=jessie'],
		['pkg:apk/alpine/curl@7.83.0-r0?arch=x86&distro=alpine-3.20', 'pkg:apk/alpine/curl@7.83.0-r0?distro=alpine-3.20'],
		['pkg:rpm/fedora/curl@7.50.3-1.fc25?epoch=1&arch=i386&distro=fedora-25',
			'pkg:rpm/fedora/curl@7.50.3-1.fc25?distro=fedora-25&epoch=1'],
		['pkg:bitnami/Wordpress@6.2.0?arch=arm64&distro=debian-12', 'pkg:bitnami/wordpress@6.2.0?distro=debian-12'],
		['pkg:julia/A@1?uuid=u&x=y', 'pkg:julia/A@1?uuid=u'],
		['pkg:swid/Acme/Enterprise@1.0?tag_id=75b8&x=y', 'pkg:swid/Acme/Enterprise@1.0?tag_id=75b8'],
		['pkg:generic/a%20b@1%2F2?download_url=https://x', 'pkg:generic/a%20b@1%2F2'],
		['pkg:unknown/N/A@1', 'pkg:unknown/N/A@1'],
	])('gives the key it gave before: %s', (purl, key) => {
		expect(keyOf(purl)).toBe(key);
	});

	it('gives every purl that its reader takes the key it gave before, and reads the others of all types but Maven', () => {
		// The key of before, written out here again on purpose: the reader of the library applied twice.
		const preserved: Record<string, string[]> = { oci: ['repository_url'], deb: ['distro'] };
		const keyBefore = (purl: string): string | null => {
			try {
				const p = PackageURL.fromString(purl);
				const kept = Object.fromEntries((preserved[p.type] ?? [])
					.filter((k) => p.qualifiers?.[k] != null).map((k) => [k, p.qualifiers![k]]));
				return new PackageURL(p.type, p.namespace, p.name, p.version, Object.keys(kept).length ? kept : undefined).toString();
			} catch {
				return null;
			}
		};
		const types = ['golang', 'swift', 'cran', 'oci', 'conan', 'maven', 'mlflow', 'pub', 'npm', 'pypi', 'hex', 'deb', 'xyz'];
		const versions = ['', '@1.18', '@v1.18', '@v1.18.0', '@v1', '@v1.2.3-rc1', '@v1.2.3%2Bincompatible',
			'@v0.0.0-20210101000000-abcdefabcdef', '@va'];
		const counts = { before: 0, now: 0 };
		const refused: Record<string, number> = {};
		const wrong: string[] = [];
		for (const type of types) for (const namespace of ['', 'ns/', 'github.com/a/', 'Ns/'])
			for (const name of ['stdlib', 'Foo-Bar', 'a.b', 'A_b']) for (const version of versions)
				for (const qualifiers of ['', '?channel=stable', '?repository_url=docker.io', '?distro=debian-12']) {
					const purl = `pkg:${type}/${namespace}${name}${version}${qualifiers}`;
					const before = keyBefore(purl);
					const key = keyOf(purl);
					if (before !== null) {
						counts.before++;
						if (key !== before) wrong.push(purl);
					} else if (key.startsWith(`pkg:${type}/`)) {
						counts.now++;
					} else {
						refused[type] = (refused[type] ?? 0) + 1;
					}
				}
		expect(wrong).toEqual([]);
		expect(counts).toEqual({ before: 5420, now: 1924 });
		expect(refused).toEqual({ maven: 144 });
	});

	it('takes time linear in the length of such a purl', () => {
		// Compared with === here: a failure would otherwise print a diff of a million characters.
		const name = 'a'.repeat(1000000);
		expect(keyOf(`pkg:golang/${name}@v1.18`) === `pkg:golang/${name}@v1.18`).toBe(true);
	}, 2000);
});

describe('bomComponentExtractor.extractBomComponents (legacy shim)', () => {
	it('still returns just the components list', () => {
		const bom = { components: [{ purl: 'pkg:npm/foo@1.0' }] };
		expect(extractBomComponents(bom)).toHaveLength(1);
	});
});
