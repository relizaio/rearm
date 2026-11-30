/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.reliza.common.Utils;
import io.reliza.model.DownloadLogData.DownloadConfig;
import io.reliza.model.DownloadLogData.DownloadType;

/**
 * FDAW-117 row 4 (REQ-212): the package zip's download-log row keeps its type, head and version number through
 * the JSONB record, and a row written before reads them as null.
 */
class DownloadLogDataTest {

	@Test
	void aPackageZipRowRoundTripsThroughTheRecord() {
		UUID head = UUID.randomUUID();
		DownloadLogData dld = new DownloadLogData();
		dld.setOrg(UUID.randomUUID());
		dld.setDownloadType(DownloadType.PACKAGE_ZIP_DOWNLOAD);
		dld.setDownloadConfig(DownloadConfig.builder().submissionUuid(head).submissionVersion(3).build());
		Map<String, Object> record = Utils.dataToRecord(dld);
		DownloadLogData back = Utils.OM.convertValue(record, DownloadLogData.class);
		assertEquals(DownloadType.PACKAGE_ZIP_DOWNLOAD, back.getDownloadType());
		assertEquals(head, back.getDownloadConfig().getSubmissionUuid());
		assertEquals(3, back.getDownloadConfig().getSubmissionVersion());
	}

	@Test
	void aRowWrittenBeforeReadsTheNewFieldsAsNull() {
		UUID release = UUID.randomUUID();
		Map<String, Object> record = Map.of("downloadType", "SBOM_EXPORT", "downloadConfig",
				Map.of("releaseUuid", release.toString()));
		DownloadLogData back = Utils.OM.convertValue(record, DownloadLogData.class);
		assertEquals(release, back.getDownloadConfig().getReleaseUuid());
		assertNull(back.getDownloadConfig().getSubmissionUuid());
		assertNull(back.getDownloadConfig().getSubmissionVersion());
		assertNull(back.getDownloadConfig().getSubmissionActsSha256(), "FDAW-12: a row written before has no mark");
	}

	/** FDAW-12 row 13 (c) (REQ-315): the mark of the acts a zip listed keeps its text through the record. */
	@Test
	void theZipRowsMarkRoundTripsThroughTheRecord() {
		String mark = "ddba6e48cbc8108c4ec2f1ca72403ba9ade000f8894b4a63dc51f203b7b070e6";
		DownloadLogData dld = new DownloadLogData();
		dld.setOrg(UUID.randomUUID());
		dld.setDownloadType(DownloadType.PACKAGE_ZIP_DOWNLOAD);
		dld.setDownloadConfig(DownloadConfig.builder().submissionUuid(UUID.randomUUID()).submissionVersion(1)
				.submissionActsSha256(mark).build());
		Map<String, Object> record = Utils.dataToRecord(dld);
		assertEquals(mark, ((Map<?, ?>) record.get("downloadConfig")).get("submissionActsSha256"),
				"the key Q2 reads");
		DownloadLogData back = Utils.OM.convertValue(record, DownloadLogData.class);
		assertEquals(mark, back.getDownloadConfig().getSubmissionActsSha256());
	}
}
