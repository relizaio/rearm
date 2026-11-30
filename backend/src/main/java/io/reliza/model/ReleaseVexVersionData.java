/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import io.reliza.model.ReleaseSbomWriter.Kind;
import lombok.Data;

/**
 * One immutable release VEX version as the service reads it (FDAW-25 3.2). {@code sbomSerial} and
 * {@code sbomVersion} are the release SBOM pin it describes. The record carries who wrote it: the TEA
 * publish is the only writer, so the release SBOM's {@link Kind} serves and no writer type exists.
 */
@Data
public class ReleaseVexVersionData {

	public static final String WRITER_KEY = "writer";

	private UUID uuid;
	private int version;
	private UUID org;
	private UUID release;
	private String profileName;
	private UUID artifact;
	private String sha256;
	private String contentDigest;
	private UUID sbomSerial;
	private int sbomVersion;
	private ZonedDateTime createdDate;
	private UUID createdBy;
	private Kind writer;

	/** The pin this version is. */
	public ReleaseVexRef toRef() {
		return new ReleaseVexRef(uuid, version, sha256, artifact, sbomSerial, sbomVersion);
	}

	/** The JSONB record: the writer key, absent when null. */
	public Map<String, Object> toRecordData() {
		Map<String, Object> m = new LinkedHashMap<>();
		if (null != writer) m.put(WRITER_KEY, writer.name());
		return m;
	}

	public static ReleaseVexVersionData dataFromRecord(ReleaseVexVersion v) {
		if (v.getSchemaVersion() != 0) {
			throw new IllegalStateException("release VEX version schema version is " + v.getSchemaVersion()
					+ ", which is not currently supported");
		}
		ReleaseVexVersionData d = new ReleaseVexVersionData();
		d.setUuid(v.getUuid());
		d.setVersion(v.getVersion());
		d.setOrg(v.getOrg());
		d.setRelease(v.getRelease());
		d.setProfileName(v.getProfileName());
		d.setArtifact(v.getArtifact());
		d.setSha256(v.getSha256());
		d.setContentDigest(v.getContentDigest());
		d.setSbomSerial(v.getSbomSerial());
		d.setSbomVersion(v.getSbomVersion());
		d.setCreatedDate(v.getCreatedDate());
		d.setCreatedBy(v.getCreatedBy());
		Map<String, Object> rd = null == v.getRecordData() ? Map.of() : v.getRecordData();
		Object w = rd.get(WRITER_KEY);
		if (null != w) d.setWriter(Kind.valueOf(w.toString()));
		return d;
	}
}
