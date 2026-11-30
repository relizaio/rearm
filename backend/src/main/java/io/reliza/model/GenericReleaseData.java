/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model;

import java.time.ZonedDateTime;
import java.util.UUID;

public interface GenericReleaseData {
	
	public UUID getUuid();
	
	public ZonedDateTime getCreatedDate();
	
	public String getVersion();

	/**
	 * The line order of an ingested release (TPF-182, design 3.5.1), read first by
	 * {@code ReleaseData.ReleaseVersionComparator}; null for every other release.
	 */
	public default String getLineOrder() {
		return null;
	}
}
