/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.util.unit.DataSize;

import tools.jackson.databind.json.JsonMapper;

/**
 * TPF-281 architecture section 4, row T-1473: the cap on the unpacked size is read from
 * {@code relizaprops.maxUnpackedUploadSize} of the backend's own {@code application.yaml} and defaults to the upload
 * limit (decision D12): {@code MAX_UNPACKED_UPLOAD_SIZE}, else {@code MAX_UPLOAD_SIZE}, else 50MB. Each case boots a
 * small context with that file as a property source and the case's variables on top, and reads the cap of the
 * resolver bean it creates.
 */
class CompressedUploadCapPropertyTest {

	private static List<PropertySource<?>> applicationYaml() {
		try {
			return new YamlPropertySourceLoader().load("application.yaml", new FileSystemResource("application.yaml"));
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private static long capWith(String... variables) {
		long[] cap = new long[1];
		new ApplicationContextRunner()
				.withInitializer(ctx -> applicationYaml().forEach(ctx.getEnvironment().getPropertySources()::addLast))
				.withPropertyValues(variables)
				.withBean(MultipartProperties.class, MultipartProperties::new)
				.withBean(JsonMapper.class, () -> JsonMapper.builder().build())
				.withBean(CompressedUploadResolver.class)
				.run(ctx -> cap[0] = ctx.getBean(CompressedUploadResolver.class).maxUnpackedBytes());
		return cap[0];
	}

	@Test
	void theCapDefaultsToTheUploadLimit() {
		assertEquals(DataSize.ofMegabytes(7).toBytes(), capWith("MAX_UPLOAD_SIZE=7MB"), "MAX_UPLOAD_SIZE alone");
		assertEquals(DataSize.ofMegabytes(9).toBytes(), capWith("MAX_UPLOAD_SIZE=7MB", "MAX_UNPACKED_UPLOAD_SIZE=9MB"),
				"both set");
		assertEquals(DataSize.ofMegabytes(50).toBytes(), capWith(), "neither");
	}
}
