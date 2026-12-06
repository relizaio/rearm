/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;

/**
 * TPF-287, mutation round 1: the upload key check reaches the CE backend by the sync script, which mirrors shared code
 * only. The two new classes and the tests of this task must name no SAAS-only type (nothing under a {@code saas}
 * package) and must not be listed in the sync's excludes, or the CE mirror stops compiling or loses the endpoint.
 */
class UploadCheckSharedTypesTest {

	private static final List<String> MAIN = List.of("src/main/java/io/reliza/ws/UploadCheckController.java",
			"src/main/java/io/reliza/ws/UploadCheckFilter.java");
	private static final List<String> TESTS = List.of("src/test/java/io/reliza/ws/UploadCheckFilterTest.java",
			"src/test/java/io/reliza/ws/UploadCheckServerIntegrationTest.java", "src/test/java/io/reliza/ws/UploadCheckWireContractTest.java",
			"src/test/java/io/reliza/ws/UploadCheckWireContractIntegrationTest.java");

	private static boolean isImport(String line) {
		return line.startsWith("import ");
	}

	@Test
	void theNewClassesImportSharedTypesOnly() throws IOException {
		for (String file : MAIN) {
			List<String> lines = Files.readAllLines(Path.of(file));
			List<String> imports = lines.stream().filter(UploadCheckSharedTypesTest::isImport).toList();
			assertFalse(imports.isEmpty(), file);
			for (String line : imports) {
				assertTrue(line.startsWith("import java.") || line.startsWith("import jakarta.") || line.startsWith("import org.springframework.")
						|| line.startsWith("import lombok.") || line.startsWith("import io.reliza."), file + ": " + line);
			}
			for (String line : lines) {
				assertFalse(line.contains("io.reliza.saas") || line.contains(".saas."), file + ": " + line);
			}
		}
	}

	@Test
	void noTypeOfTheTasksTestsIsSaasOnly() throws IOException {
		for (String file : TESTS) {
			for (String line : Files.readAllLines(Path.of(file))) {
				assertFalse(line.contains("io.reliza.saas") || line.contains(".saas."), file + ": " + line);
			}
		}
	}

	/**
	 * TPF-287 round 2 (T-2): the filter is created in App and registered on the programmatic chain only (design 3.7, D6); a
	 * Spring component would be a second registration at servlet level and a bean other code can inject.
	 */
	@Test
	void theFilterIsNotASpringComponentAndNothingStereotypedRegistersIt() throws IOException {
		assertFalse(AnnotatedElementUtils.hasAnnotation(UploadCheckFilter.class, Component.class), "no @Component, @Service or similar");
		assertFalse(AnnotatedElementUtils.hasAnnotation(UploadCheckFilter.class, Configuration.class));
		for (Method m : UploadCheckFilter.class.getDeclaredMethods()) {
			assertFalse(m.isAnnotationPresent(Bean.class), m.getName());
		}
		for (String line : Files.readAllLines(Path.of(MAIN.get(1)))) {
			assertFalse(line.trim().startsWith("@Component") || line.trim().startsWith("@Service") || line.trim().startsWith("@Configuration"), line);
		}
	}

	@Test
	void theSyncMirrorsTheNewFiles() throws IOException {
		// the excludes file belongs to this repository's sync tooling; the CE mirror does not carry it
		assumeTrue(Files.exists(Path.of("ce-sync-excludes.txt")));
		List<String> excludes = Files.readAllLines(Path.of("ce-sync-excludes.txt")).stream().filter(l -> !l.startsWith("#")).toList();
		for (String name : List.of("UploadCheckController", "UploadCheckFilter", "UploadCheckFilterTest", "UploadCheckServerIntegrationTest",
				"UploadCheckWireContractTest", "UploadCheckWireContractIntegrationTest", "UploadCheckSharedTypesTest")) {
			assertEquals(List.of(), excludes.stream().filter(l -> l.contains(name)).toList(), name + " is mirrored to CE");
		}
	}
}
