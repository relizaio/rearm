/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Test data uses RFC 2606 example domains, not the company's, the product's or the SaaS hosts
 * (ai-agents/integration-merge-check.md section 8, "secrets or internal hosts in test data"). A test
 * that asserts a value production emits may name a host; its file is pinned in ALLOWED with the exact
 * number of matching lines, so a new invented value in that file fails too (FDAW-408).
 */
class TestSourcesExampleDomainsTest {

	static final String COMPANY_HOST = "reliza.io";
	static final String PRODUCT_HOST = "rearmhq.com";
	static final String SAAS_HOST = "relizahub.com";

	static final Pattern HOSTS = Pattern.compile("(?i)(?<![a-z0-9.-])(?:[a-z0-9-]+\\.)*(?:"
			+ Pattern.quote(COMPANY_HOST) + "|" + Pattern.quote(PRODUCT_HOST) + "|" + Pattern.quote(SAAS_HOST)
			+ ")(?![a-z0-9-])");

	/** The licence header line some files carry; skipped among a file's first five lines. */
	static final String HEADER = "* https://" + COMPANY_HOST;

	static final Path ROOT = Path.of("src/test/java");
	static final String SELF = "io/reliza/common/TestSourcesExampleDomainsTest.java";

	/**
	 * Files whose tests assert a value production emits, each with the exact number of non-header lines
	 * that match HOSTS. A new matching line in one of them changes the count and fails the guard: swap it
	 * for an example domain, or, if it too asserts a production value, raise the pin with a reason.
	 */
	static final Map<String, Integer> ALLOWED = Map.of(
			// BrandingPreset defaults (BrandingPreset.java:41-45)
			"io/reliza/service/BrandingServiceTest.java", 5,
			// the same defaults on the wire
			"io/reliza/ws/BrandingControllerTest.java", 3,
			// the default support e-mail in production mail text
			"io/reliza/service/BrandedEmailTextTest.java", 2,
			// the orientation document's real download source
			"io/reliza/ws/OrientationInstallCliContractTest.java", 1,
			// ReARM's own image purl
			"io/reliza/common/UtilsPurlCoordinateTest.java", 2,
			// ReARM's own image purl: self identity is the point of the test
			"io/reliza/service/SbomComponentBomDiffSelfIdentityTest.java", 1);

	/** Line numbers (1-based) of the non-header lines of a file that match HOSTS. */
	static List<Integer> matchingLines(Path file) throws IOException {
		List<String> lines = Files.readAllLines(file);
		List<Integer> hits = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			String line = lines.get(i);
			if (i < 5 && line.strip().equals(HEADER)) continue;
			if (HOSTS.matcher(line).find()) hits.add(i + 1);
		}
		return hits;
	}

	static String rel(Path file) {
		return ROOT.relativize(file).toString().replace('\\', '/');
	}

	@Test
	void testSourcesNameExampleDomainsNotTheCompanysHosts() throws IOException {
		List<String> offenders = new ArrayList<>();
		Map<String, Integer> seen = new TreeMap<>();
		int files = 0;
		try (Stream<Path> walk = Files.walk(ROOT)) {
			for (Path file : (Iterable<Path>) walk.filter(p -> p.toString().endsWith(".java")).sorted()::iterator) {
				files++;
				String rel = rel(file);
				if (rel.equals(SELF)) continue;
				List<Integer> hits = matchingLines(file);
				Integer pinned = ALLOWED.get(rel);
				if (pinned == null) {
					for (int line : hits) offenders.add(rel + ":" + line);
				} else {
					seen.put(rel, hits.size());
					if (hits.size() != pinned) {
						offenders.add(rel + ": " + hits.size() + " matching lines, pinned " + pinned + ", at lines " + hits);
					}
				}
			}
		}
		assertTrue(files > 1000, "walked " + files + " test sources from " + ROOT.toAbsolutePath());
		assertEquals(ALLOWED.keySet().stream().sorted().toList(), List.copyOf(seen.keySet()),
				"every pinned file is a test source under " + ROOT);
		assertEquals(List.of(), offenders,
				"test data uses RFC 2606 example domains (integration-merge-check.md section 8); pin only values production emits");
	}

	@Test
	void everyPinnedFileHoldsExactlyItsPinnedCount() throws IOException {
		for (Map.Entry<String, Integer> e : ALLOWED.entrySet()) {
			Path file = ROOT.resolve(e.getKey());
			assertTrue(Files.isRegularFile(file), e.getKey() + " is pinned but missing");
			assertTrue(e.getValue() > 0, e.getKey() + " pins zero lines: remove the entry");
			assertEquals(e.getValue().intValue(), matchingLines(file).size(),
					e.getKey() + ": matching lines differ from the pin " + e.getValue());
		}
	}

	@Test
	void thePatternMatchesTheShapesItGuardsAndNotPackageNames() {
		for (String s : List.of("x@" + COMPANY_HOST, "pkg:sid/" + COMPANY_HOST + "/A@1", "test." + SAAS_HOST,
				"https://docs." + PRODUCT_HOST, COMPANY_HOST.toUpperCase(Locale.ROOT))) {
			assertTrue(HOSTS.matcher(s).find(), "should match a guarded shape (#" + s.length() + ")");
		}
		for (String s : List.of("package io.reliza.common;", "import io.reliza.service.X;", "example.org",
				"test.example.net", COMPANY_HOST + "x", "x" + COMPANY_HOST)) {
			assertFalse(HOSTS.matcher(s).find(), "should not match: " + s);
		}
	}
}
