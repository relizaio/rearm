/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;

/**
 * TPF-287 T-1493 (D14): which error dispatches the programmatic chain claims besides its eight patterns. Exactly the
 * error dispatch of the upload key check ({@link UploadCheckController#PATH}), in every spelling the chain reads as
 * that path, and nothing else: not its other dispatch types, not the other paths of the chain, not its neighbours.
 */
class AppUploadCheckErrorDispatchTest {

	private static MockHttpServletRequest dispatch(DispatcherType type, Object original) {
		MockHttpServletRequest r = new MockHttpServletRequest("GET", "/error");
		r.setDispatcherType(type);
		if (null != original) r.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, original);
		return r;
	}

	@Test
	void theErrorDispatchOfTheCheckPathIsClaimed() {
		for (String uri : new String[] { UploadCheckController.PATH, "/api/programmatic/upload/%63heck",
				"/api/programmatic/upload/check;x=1", "/api/programmatic/%75pload/check" }) {
			assertTrue(App.isUploadCheckErrorDispatch(dispatch(DispatcherType.ERROR, uri)), uri);
		}
	}

	@Test
	void theContextPathIsNotPartOfTheCheckPath() {
		MockHttpServletRequest r = dispatch(DispatcherType.ERROR, "/ctx" + UploadCheckController.PATH);
		r.setContextPath("/ctx");
		assertTrue(App.isUploadCheckErrorDispatch(r));
		MockHttpServletRequest outside = dispatch(DispatcherType.ERROR, UploadCheckController.PATH);
		outside.setContextPath("/ctx");
		assertFalse(App.isUploadCheckErrorDispatch(outside), "outside the application");
	}

	@Test
	void noOtherDispatchOfTheCheckPathIs() {
		for (DispatcherType type : new DispatcherType[] { DispatcherType.REQUEST, DispatcherType.FORWARD, DispatcherType.ASYNC,
				DispatcherType.INCLUDE }) {
			assertFalse(App.isUploadCheckErrorDispatch(dispatch(type, UploadCheckController.PATH)), type.name());
		}
	}

	@Test
	void aMissingOrNonTextOriginalUriIsNot() {
		assertFalse(App.isUploadCheckErrorDispatch(dispatch(DispatcherType.ERROR, null)), "no original uri");
		assertFalse(App.isUploadCheckErrorDispatch(dispatch(DispatcherType.ERROR, new StringBuilder(UploadCheckController.PATH))),
				"an original uri that is not a String");
	}

	/** The error dispatches of the other seven patterns of the programmatic chain stay where they were (the browser chain). */
	@Test
	void theOtherPathsOfTheChainAreNot() {
		UUID artifact = UUID.randomUUID();
		for (String uri : new String[] { ProgrammaticGraphQlConfig.PATH, ProgrammaticTokenController.PATH, ProgrammaticSchemaController.PATH,
				DeviceAuthorizationController.DEVICE_CODE_PATH, DeviceAuthorizationController.REVOKE_PATH,
				"/api/programmatic/v1/webhook/github", "/api/programmatic/v1/artifact/" + artifact + "/download",
				"/api/programmatic/v1/artifact/" + artifact + "/rawdownload" }) {
			assertFalse(App.isUploadCheckErrorDispatch(dispatch(DispatcherType.ERROR, uri)), uri);
		}
	}

	@Test
	void theNeighboursAndOtherPathsAreNot() {
		for (String uri : new String[] { "/api/programmatic/upload", "/api/programmatic/upload/", "/api/programmatic/upload/other",
				"/api/programmatic/upload/check/x", "/api/programmatic/upload/check/", "/api/programmatic/upload/Check",
				"/api/programmatic/upload/CHECK", "/api/programmatic/upload/checks", "/api/programmatic/upload%2Fcheck",
				"/error", "/", "/tea/v0.4.0/products", "/graphql" }) {
			assertFalse(App.isUploadCheckErrorDispatch(dispatch(DispatcherType.ERROR, uri)), uri);
		}
	}

	@Test
	void aUriThatDoesNotDecodeIsNot() {
		for (String uri : new String[] { "/api/programmatic/upload/%zzheck", "/api/programmatic/upload/check%" }) {
			assertFalse(App.isUploadCheckErrorDispatch(dispatch(DispatcherType.ERROR, uri)), uri);
		}
	}
}
