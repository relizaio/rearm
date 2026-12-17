/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.ws;

import static io.reliza.ws.MultipartPartLimitServerIntegrationTest.assertAnsweredByGraphql;
import static io.reliza.ws.MultipartPartLimitServerIntegrationTest.assertPartLimit413;
import static io.reliza.ws.MultipartPartLimitServerIntegrationTest.send;
import static io.reliza.ws.MultipartPartLimitServerIntegrationTest.withParts;

import org.junit.jupiter.api.Test;

/**
 * The part limit ReARM configures (application.yaml, server.tomcat.max-part-count from MAX_UPLOAD_PART_COUNT, default
 * 200) reaches the real connector: Tomcat's own default is 50, which refused a CLI batch of 49 files. No property is
 * overridden here, so this class shares the context of the other programmatic server tests.
 */
class MultipartPartCountDefaultServerIntegrationTest extends ProgrammaticArtifactDownloadTestBase {

	private static final String PART_COUNT_MESSAGE_200 = MultipartPartLimitServerIntegrationTest.PART_COUNT_MESSAGE_10
			.replace("at most 10 multipart", "at most 200 multipart");

	@Test
	void twoHundredPartsAreAccepted() throws Exception {
		assertAnsweredByGraphql(send(http, port, withParts(200), exchanged(w.orgKey())), "200 parts (198 files)");
	}

	@Test
	void sixtyPartsAreAcceptedOverTomcatsDefaultOfFifty() throws Exception {
		assertAnsweredByGraphql(send(http, port, withParts(62), exchanged(w.orgKey())), "62 parts (60 files)");
	}

	@Test
	void twoHundredAndOnePartsAreAPartCountRefusalNamingTwoHundred() throws Exception {
		assertPartLimit413(send(http, port, withParts(201), exchanged(w.orgKey())), "PART_COUNT_LIMIT",
				PART_COUNT_MESSAGE_200, "201 parts (199 files)");
	}
}
