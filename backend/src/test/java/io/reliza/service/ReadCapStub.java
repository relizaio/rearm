/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import java.util.UUID;

import io.reliza.service.SafetyContextService.ReleaseLevels;

/** The one stub of a release whose exact read of safety levels reached its cap, for the tests of READ_CAP. */
public final class ReadCapStub {

	private ReadCapStub() {}

	/**
	 * Makes {@link SafetyContextService#appliedFor} on {@code spy} answer for {@code release} of {@code org} with
	 * its real levels and inventory, but with the read cap reached and no unread BOM. The inventory's org and
	 * canonical artifacts are kept, since the self counts read the release's own roots through them.
	 */
	public static void readCapAt(SafetyContextService spy, UUID org, UUID release) {
		doAnswer(inv -> {
			ReleaseLevels real = (ReleaseLevels) inv.callRealMethod();
			return new ReleaseLevels(real.levels(), true, real.inventoryPending(), 0, real.inventorySbomPurls(),
				real.inventoryOrg(), real.inventoryCanonicalArtifacts());
		}).when(spy).appliedFor(eq(org), argThat(n -> n != null && release.equals(n.getUuid())), anyBoolean());
	}
}
