/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.exceptions.RelizaException;
import io.reliza.model.TeaProfileData.TeaProfileScope;
import io.reliza.model.TeaProfileData.TeaPublishing;
import io.reliza.model.TeaProfileData.TeaVisibility;
import io.reliza.service.TeaProfileResolver.TeaProfileSource;
import io.reliza.service.TeaPublicationService.PublishedCounts;
import io.reliza.service.TeaProfileService.TeaEffectiveVisibility;
import io.reliza.service.TeaProfileService.TeaExposureChange;
import io.reliza.service.TeaProfileService.TeaPublicPath;

/**
 * FDAW-38 row 14 (REQ-9, FDAW-25 3.6), the profile service half: the count seam answers the engine's
 * releases and versions unchanged, and both places that build a {@link TeaExposureChange} carry both numbers.
 */
class TeaProfilePublishedVersionsTest extends TeaProfileServiceTestBase {

	private TeaPublicationService engineAnswering(PublishedCounts counts) {
		TeaPublicationService publications = mock(TeaPublicationService.class);
		when(publications.countPublishedResolvingTo(any(), any(), any())).thenReturn(counts);
		ReflectionTestUtils.setField(service, "teaPublicationService", publications);
		return publications;
	}

	@Test
	void theCountSeamAnswersTheEnginesRecordAndNoneWithoutAnEngine() {
		ReflectionTestUtils.setField(service, "teaPublicationService", null);
		assertEquals(new PublishedCounts(0, 0),
				service.countPublishedReleasesResolvingTo(org, TeaProfileScope.ORGANIZATION, null));
		engineAnswering(new PublishedCounts(4, 11));
		assertEquals(new PublishedCounts(4, 11),
				service.countPublishedReleasesResolvingTo(org, TeaProfileScope.ORGANIZATION, null));
	}

	@Test
	void anOrganizationScopeSaveCarriesBothNumbers() throws RelizaException {
		engineAnswering(new PublishedCounts(3, 7));
		TeaExposureChange x = service.assessSave(org, TeaProfileScope.ORGANIZATION, null, full());
		assertEquals(3, x.publishedReleases());
		assertEquals(7, x.publishedVersions());
	}

	@Test
	void aPerspectiveScopeSaveCarriesBothNumbers() throws RelizaException {
		engineAnswering(new PublishedCounts(3, 7));
		TeaExposureChange x = service.assessSave(org, TeaProfileScope.PERSPECTIVE, alpha.uuid(), full());
		assertEquals(3, x.publishedReleases());
		assertEquals(7, x.publishedVersions());
	}

	@Test
	void aComponentScopeSaveCarriesBothNumbers() throws RelizaException {
		engineAnswering(new PublishedCounts(3, 7));
		when(resolver.resolveForComponent(cd)).thenReturn(defaults());
		when(resolver.resolveForComponentWithRow(eq(cd), any())).thenReturn(
				resolution(TeaProfileSource.COMPONENT, cd.getUuid(), TeaVisibility.PRIVATE, TeaPublishing.ENABLED));
		TeaExposureChange x = service.assessSave(org, TeaProfileScope.COMPONENT, cd.getUuid(), override());
		assertEquals(3, x.publishedReleases());
		assertEquals(7, x.publishedVersions());
	}

	@Test
	void theTwoEarlierShapesCarryNoVersionCount() {
		TeaExposureChange seven = new TeaExposureChange(TeaEffectiveVisibility.PRIVATE, TeaEffectiveVisibility.PUBLIC,
				TeaPublicPath.ROW_PUBLIC, TeaProfileSource.ORGANIZATION, null, 5, List.of());
		assertEquals(5, seven.publishedReleases());
		assertEquals(0, seven.publishedVersions());
		TeaExposureChange nine = new TeaExposureChange(TeaEffectiveVisibility.PRIVATE, TeaEffectiveVisibility.PUBLIC,
				TeaPublicPath.ROW_PUBLIC, TeaProfileSource.ORGANIZATION, null, 5, List.of(), true, List.of());
		assertEquals(5, nine.publishedReleases());
		assertEquals(0, nine.publishedVersions());
		assertEquals(true, nine.autoPublishStarts());
	}
}
