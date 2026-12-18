/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.service.registryhash;

import java.time.Duration;

import io.reliza.ws.RelizaConfigProps.RegistryHashes;

/**
 * The configured registry bases (FDAW-168 3.9), validated: npm (metadata and files), PyPI (metadata
 * {@code pypiUrl}, files {@code pypiFilesUrl}) and Maven (metadata and files). {@link #of} is also the startup
 * check of every registry hash property: a URL or a number that fails fails the start naming the property.
 */
public record RegistryBases(RegistryBase npm, RegistryBase pypi, RegistryBase pypiFiles, RegistryBase maven) {

	/** A deadline, the fetch delay and the tick budget must be positive and at most this. */
	public static final Duration MAX_DURATION = Duration.ofMinutes(30);

	/**
	 * Validates {@code cfg} and returns its bases.
	 *
	 * @throws IllegalStateException naming the property that fails
	 */
	public static RegistryBases of(RegistryHashes cfg) {
		RegistryBases b = new RegistryBases(
				RegistryBase.parse("npmUrl", cfg.getNpmUrl(), Ecosystem.NPM, RegistryHashes.DEFAULT_NPM_URL),
				RegistryBase.parse("pypiUrl", cfg.getPypiUrl(), Ecosystem.PYPI, RegistryHashes.DEFAULT_PYPI_URL),
				RegistryBase.parse("pypiFilesUrl", cfg.getPypiFilesUrl(), Ecosystem.PYPI,
						RegistryHashes.DEFAULT_PYPI_FILES_URL),
				RegistryBase.parse("mavenUrl", cfg.getMavenUrl(), Ecosystem.MAVEN, RegistryHashes.DEFAULT_MAVEN_URL));
		duration("fetchDelay", cfg.getFetchDelay());
		duration("metadataDeadline", cfg.getMetadataDeadline());
		duration("fileDeadline", cfg.getFileDeadline());
		duration("tickBudget", cfg.getTickBudget());
		positive("maxFileBytes", cfg.getMaxFileBytes());
		positive("requestsPerSecond", cfg.getRequestsPerSecond());
		positive("batchSize", cfg.getBatchSize());
		return b;
	}

	/** The base metadata requests go to. */
	public RegistryBase metadata(Ecosystem e) {
		return switch (e) {
			case NPM -> npm;
			case PYPI -> pypi;
			case MAVEN -> maven;
		};
	}

	/** The base returned or built file URLs must be under: npm and Maven their metadata base, PyPI its files base. */
	public RegistryBase files(Ecosystem e) {
		return switch (e) {
			case NPM -> npm;
			case PYPI -> pypiFiles;
			case MAVEN -> maven;
		};
	}

	/** Whether {@code e}'s lookups go through a configured mirror rather than the public default. */
	public boolean mirror(Ecosystem e) {
		return !metadata(e).isDefault() || !files(e).isDefault();
	}

	private static void duration(String property, Duration d) {
		if (null == d || d.isZero() || d.isNegative() || d.compareTo(MAX_DURATION) > 0) {
			throw new IllegalStateException("relizaprops.registryHashes." + property
					+ " must be a positive duration of at most PT30M");
		}
	}

	private static void positive(String property, long n) {
		if (n <= 0) throw new IllegalStateException("relizaprops.registryHashes." + property + " must be positive");
	}
}
