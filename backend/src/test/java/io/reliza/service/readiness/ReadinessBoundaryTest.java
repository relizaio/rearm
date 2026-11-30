/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.readiness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * FDAW-16 row 6 (REQ-170): the readiness core and its four records import no Pro or CE package, no repository and
 * no service outside the core, and inject nothing, so it never writes and copies to CE unchanged. Sources are read
 * relative to the backend directory the test runs in, as {@code SubmissionProPlacementTest} reads them.
 */
class ReadinessBoundaryTest {

	static final List<Pattern> FORBIDDEN = List.of(
			Pattern.compile("^import io\\.reliza\\.(.*\\.)?(saas|oss)\\."),
			Pattern.compile("^import io\\.reliza\\.repositories\\."),
			Pattern.compile("^import io\\.reliza\\.service\\.(?!readiness\\.)"),
			Pattern.compile("@Autowired"));

	static final Path ROOT = Path.of("src/main/java/io/reliza");

	static List<String> hits(Path file) throws IOException {
		List<String> out = new ArrayList<>();
		for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
			for (Pattern p : FORBIDDEN) {
				if (p.matcher(line).find()) out.add(file + ": " + line);
			}
		}
		return out;
	}

	@Test
	void theCoreImportsNothingThatReadsOrWrites() throws IOException {
		List<Path> files = new ArrayList<>();
		try (Stream<Path> walk = Files.walk(ROOT.resolve("service/readiness"))) {
			walk.filter(p -> p.toString().endsWith(".java")).forEach(files::add);
		}
		for (String model : List.of("BuildCheck", "EngineCheck", "CheckRow", "CheckSummary")) {
			files.add(ROOT.resolve("model/" + model + ".java"));
		}
		assertTrue(files.size() >= 20, "files read: " + files.size());
		List<String> hits = new ArrayList<>();
		for (Path f : files) hits.addAll(hits(f));
		assertEquals(List.of(), hits);
	}

	@Test
	void controlThePatternsFindTheService() throws IOException {
		List<String> hits = hits(ROOT.resolve("service/saas/SubmissionService.java"));
		for (Pattern p : FORBIDDEN.subList(0, 3)) {
			assertTrue(hits.stream().anyMatch(h -> p.matcher(h.substring(h.indexOf(": ") + 2)).find()), p.pattern());
		}
	}
}
