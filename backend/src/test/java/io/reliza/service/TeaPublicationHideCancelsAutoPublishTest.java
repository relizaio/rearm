/**
* Copyright Reliza Incorporated. 2019 - 2026. All rights reserved.
*/

package io.reliza.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import io.reliza.model.Release;
import io.reliza.model.ReleaseData;
import io.reliza.model.TeaPublicationData;
import io.reliza.repositories.ReleaseRepository;
import io.reliza.service.TeaPublicationService.TeaPublicationState;
import io.reliza.service.TeaPublicationService.TeaPublishMode;
import io.reliza.service.oss.OssReleaseService.AcollectionMode;

/**
 * FDAW-36b (FDAW-56), architecture FDAW-36 r4 row 33, the hide half (F-16): a person's hide
 * cancels publish at shipped's pending request in its own commit, once, after the release save;
 * a hide that writes nothing (the head already HIDDEN) cancels nothing; a hand-built rig with no
 * repository cancels nothing.
 */
class TeaPublicationHideCancelsAutoPublishTest extends TeaPublicationServiceTestBase {

	private ReleaseRepository wireRepository() {
		ReleaseRepository releaseRepository = mock(ReleaseRepository.class);
		ReflectionTestUtils.setField(service, "releaseRepository", releaseRepository);
		return releaseRepository;
	}

	@Test
	void aHideCancelsTheAutoPublishRequestOnceAfterTheReleaseSave() throws Exception {
		ReleaseRepository releaseRepository = wireRepository();
		publish(TeaPublishMode.PUBLISH);
		clearInvocations(oss);

		TeaPublicationData hidden = service.hide(release.getUuid(), "pulled", WU);

		assertEquals(TeaPublicationState.HIDDEN, hidden.getState());
		verify(releaseRepository, times(1)).cancelAutoPublishRequest(release.getUuid());
		InOrder order = inOrder(oss, releaseRepository, hook);
		order.verify(oss).saveRelease(any(Release.class), any(ReleaseData.class), any(), anyBoolean(),
				any(AcollectionMode.class));
		order.verify(releaseRepository).cancelAutoPublishRequest(release.getUuid());
		order.verify(hook).onReleaseTeaHidden(any(), any());
	}

	@Test
	void aHideOfAnAlreadyHiddenHeadCancelsNothing() throws Exception {
		ReleaseRepository releaseRepository = wireRepository();
		publish(TeaPublishMode.PUBLISH);
		service.hide(release.getUuid(), null, WU);
		clearInvocations(releaseRepository);

		TeaPublicationData again = service.hide(release.getUuid(), null, WU);

		assertEquals(TeaPublicationState.HIDDEN, again.getState());
		verify(releaseRepository, never()).cancelAutoPublishRequest(any());
	}

	@Test
	void withNoRepositoryTheHideCancelsNothing() throws Exception {
		ReleaseRepository unused = mock(ReleaseRepository.class);
		publish(TeaPublishMode.PUBLISH);

		TeaPublicationData hidden = service.hide(release.getUuid(), null, WU);

		assertEquals(TeaPublicationState.HIDDEN, hidden.getState());
		verifyNoInteractions(unused);
		assertEquals(null, ReflectionTestUtils.getField(service, "releaseRepository"));
	}
}
