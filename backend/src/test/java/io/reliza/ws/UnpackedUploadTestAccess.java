/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import org.springframework.web.multipart.MultipartFile;

/** Lets a test outside this package make the view of a marked part over a part it holds (TPF-282). */
public final class UnpackedUploadTestAccess {

	private UnpackedUploadTestAccess() {}

	/** The view of {@code gzipPart} whose verified unpacked size is {@code size}. */
	public static MultipartFile view(MultipartFile gzipPart, long size) {
		return new UnpackedUpload(gzipPart, size);
	}
}
