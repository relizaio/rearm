/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.Optional;
import java.util.UUID;

import io.reliza.model.FdaPremarketSwitch;

/**
 * The FDA premarket (preview) switch as the shared fetchers and the TEA hook read it (FDAW-164 3.2, 3.8):
 * implemented by the ReARM Pro {@code FdaPremarketSwitchService} and injected {@code @Autowired(required = false)},
 * as {@link SubmissionHook} is. CE has no implementation: a null gate means no gate, and CE already answers
 * EDITION_UNSUPPORTED to every act.
 */
public interface FdaPremarketGate {

	/**
	 * Empty when FDA premarket is offered to {@code org}; otherwise the fixed text that says why not (not
	 * available on the installation, or switched off by the organization).
	 */
	Optional<String> refusalText(UUID org);

	/** The switch of {@code org} as the GraphQL type {@code FdaPremarketSwitch} answers it. */
	FdaPremarketSwitch state(UUID org);
}
