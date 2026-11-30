/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.reliza.exceptions.PackageRetainedException;
import io.reliza.model.ComponentData;
import io.reliza.model.OrganizationData;

/**
 * The package retention guard (task FDAW-12, operator decision O9): a component or an organisation that holds
 * package versions is archived only once each version has a recorded zip download that lists all its acts.
 * Every door that archives one calls {@link #lock} before its first row lock, then asks here before its status
 * write. The answer comes from the optional Pro {@link PackageRetentionHook}; with no hook (CE) nothing is locked
 * and every answer is empty. Shared code names no Pro class: the hook builds the {@link Refusal}.
 */
@Service
public class PackageRetentionGuard {

	/** A refused archive: how many versions block it, the text that names them, and the text with the count only. */
	public record Refusal(int count, String named, String countOnly) {}

	@Autowired(required = false)
	private PackageRetentionHook hook;

	/** The organisation's retention lock, exclusive, until the caller's transaction ends; nothing without a hook. */
	public void lock(UUID org) {
		if (null != hook) hook.lock(org);
	}

	/** The refusal of an archive of {@code cd}, or empty; no exception and no lock. */
	public Optional<Refusal> ofComponent(ComponentData cd) {
		return null == hook ? Optional.empty() : hook.ofComponent(cd);
	}

	/** The refusal of an archive of {@code od}, or empty; no exception and no lock. */
	public Optional<Refusal> ofOrganization(OrganizationData od) {
		return null == hook ? Optional.empty() : hook.ofOrganization(od);
	}

	/** Throws {@link PackageRetainedException} when an archive of {@code cd} is refused. */
	public void assertComponentArchivable(ComponentData cd) {
		Optional<Refusal> r = ofComponent(cd);
		if (r.isPresent()) throw refusal(r.get());
	}

	/** Throws {@link PackageRetainedException} when an archive of {@code od} is refused. */
	public void assertOrganizationArchivable(OrganizationData od) {
		Optional<Refusal> r = ofOrganization(od);
		if (r.isPresent()) throw refusal(r.get());
	}

	private static PackageRetainedException refusal(Refusal r) {
		return new PackageRetainedException(r.count(), r.named(), r.countOnly());
	}
}
