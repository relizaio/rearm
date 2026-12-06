/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Map;

import org.springframework.web.multipart.MultipartFile;

import io.reliza.common.CommonVariables;
import io.reliza.common.UploadCompression;
import io.reliza.exceptions.RelizaException;

/**
 * The file of a multipart part sent with {@code fileCompression: GZIP}, as every reader sees it: the original bytes
 * (task TPF-281, decision D5). A view over the stored part, not a copy: {@link CompressedUploadResolver} proved the
 * part is one complete gzip member and counted its unpacked size, which {@link #getSize()} returns; every
 * {@link #getInputStream()} opens the part again and inflates it. Nothing is held on the heap between reads and no
 * temporary file is written. Name, original file name and content type are the part's, so the stored file name is the
 * one the client sent.
 */
public final class UnpackedUpload implements MultipartFile {

	/** The text of the backstop refusal (decision D3). */
	static final String NOT_UNPACKED_MESSAGE = "fileCompression was set for a file this server did not unpack";

	private final MultipartFile part;
	private final long size;

	UnpackedUpload(MultipartFile part, long size) {
		this.part = part;
		this.size = size;
	}

	/**
	 * The backstop at the readers (decision D3): the {@code file} of an artifact input map, or null when it holds none.
	 * Throws when the map says {@code fileCompression: GZIP} and its file is not an {@link UnpackedUpload}, so a reader
	 * is never handed packed bytes as the artifact even if the resolver and the GraphQL handler ever read a request
	 * differently. It should never fire.
	 */
	public static MultipartFile fileOf(Map<String, Object> artifactMap) throws RelizaException {
		Object file = artifactMap.get(CommonVariables.ARTIFACT_FILE_FIELD);
		if (UploadCompression.GZIP == UploadCompression.parse(artifactMap.get(CommonVariables.FILE_COMPRESSION_FIELD))
				&& !(file instanceof UnpackedUpload)) {
			throw new RelizaException(NOT_UNPACKED_MESSAGE);
		}
		return file instanceof MultipartFile mf ? mf : null;
	}

	@Override
	public String getName() {
		return part.getName();
	}

	@Override
	public String getOriginalFilename() {
		return part.getOriginalFilename();
	}

	@Override
	public String getContentType() {
		return part.getContentType();
	}

	@Override
	public boolean isEmpty() {
		return 0 == size;
	}

	/** The unpacked size, counted when the part was verified. */
	@Override
	public long getSize() {
		return size;
	}

	@Override
	public byte[] getBytes() throws IOException {
		try (InputStream in = getInputStream()) {
			return in.readAllBytes();
		}
	}

	/** A fresh inflating stream over the part, held to the verified size. */
	@Override
	public InputStream getInputStream() throws IOException {
		return new StrictGzipReader(part.getInputStream(), size);
	}

	@Override
	public void transferTo(File dest) throws IOException, IllegalStateException {
		try (InputStream in = getInputStream(); OutputStream out = Files.newOutputStream(dest.toPath())) {
			in.transferTo(out);
		}
	}
}
