/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import org.springframework.web.multipart.MultipartResolver;

import tools.jackson.databind.json.JsonMapper;

/** Lets a test outside this package build a {@link CompressedUploadResolver} over a stand-in delegate (TPF-281). */
public final class CompressedUploadResolverTestAccess {

	private CompressedUploadResolverTestAccess() {}

	public static MultipartResolver resolver(MultipartResolver delegate, long maxUnpackedBytes) {
		return new CompressedUploadResolver(delegate, JsonMapper.builder().build(), maxUnpackedBytes);
	}
}
