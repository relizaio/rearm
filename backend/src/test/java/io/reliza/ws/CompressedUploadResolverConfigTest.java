/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.Part;
import tools.jackson.databind.json.JsonMapper;

/**
 * TPF-282 mutation round: how {@link CompressedUploadResolver} is built from the application's properties: the cap
 * from {@code relizaprops.maxUnpackedUploadSize}, and the delegate's multipart settings from {@link MultipartProperties}
 * as Boot configures its own resolver. Each case boots a small context with the resolver as a bean.
 */
class CompressedUploadResolverConfigTest {

	private static void withResolver(MultipartProperties properties, String cap, Consumer<CompressedUploadResolver> check) {
		new ApplicationContextRunner()
				.withPropertyValues("relizaprops.maxUnpackedUploadSize=" + cap)
				.withBean(MultipartProperties.class, () -> properties)
				.withBean(JsonMapper.class, () -> JsonMapper.builder().build())
				.withBean(CompressedUploadResolver.class)
				.run(ctx -> {
					assertNull(ctx.getStartupFailure(), "the resolver is built from the property");
					check.accept(ctx.getBean(CompressedUploadResolver.class));
				});
	}

	private static MockHttpServletRequest multipart(String contentType) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/programmatic/graphql");
		request.setContentType(contentType);
		return request;
	}

	@Test
	void theCapIsTheValueOfItsOwnProperty() {
		withResolver(new MultipartProperties(), "3MB", r -> assertEquals(DataSize.ofMegabytes(3).toBytes(), r.maxUnpackedBytes()));
		withResolver(new MultipartProperties(), "700KB", r -> assertEquals(DataSize.ofKilobytes(700).toBytes(), r.maxUnpackedBytes()));
		withResolver(new MultipartProperties(), "123B", r -> assertEquals(123, r.maxUnpackedBytes()));
	}

	@Test
	void strictServletComplianceIsTheBootSettingNotItsOpposite() {
		MultipartProperties lenient = new MultipartProperties();
		MultipartProperties strict = new MultipartProperties();
		strict.setStrictServletCompliance(true);
		withResolver(lenient, "1MB", r -> {
			assertTrue(r.isMultipart(multipart("multipart/form-data; boundary=x")), "form data");
			assertTrue(r.isMultipart(multipart("multipart/mixed; boundary=x")), "multipart/mixed is accepted when not strict");
			assertFalse(r.isMultipart(multipart("application/json")), "JSON");
		});
		withResolver(strict, "1MB", r -> {
			assertTrue(r.isMultipart(multipart("multipart/form-data; boundary=x")), "form data");
			assertFalse(r.isMultipart(multipart("multipart/mixed; boundary=x")), "multipart/mixed is refused when strict");
			assertFalse(r.isMultipart(multipart("application/json")), "JSON");
		});
	}

	/** The part list is read when the request is resolved, or only when something asks for it. */
	@Test
	void lazyResolutionIsTheBootSetting() {
		MultipartProperties eager = new MultipartProperties();
		MultipartProperties lazy = new MultipartProperties();
		lazy.setResolveLazily(true);
		withResolver(eager, "1MB", r -> assertEquals(1, partListReadsOfAnErrorDispatch(r), "eager"));
		withResolver(lazy, "1MB", r -> assertEquals(0, partListReadsOfAnErrorDispatch(r), "lazy"));
	}

	private static int partListReadsOfAnErrorDispatch(CompressedUploadResolver resolver) {
		List<Integer> reads = new ArrayList<>();
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/programmatic/graphql") {
			@Override
			public Collection<Part> getParts() {
				reads.add(1);
				return List.of();
			}
		};
		request.setContentType("multipart/form-data; boundary=x");
		request.setDispatcherType(DispatcherType.ERROR);
		resolver.resolveMultipart(request);
		return reads.size();
	}
}
