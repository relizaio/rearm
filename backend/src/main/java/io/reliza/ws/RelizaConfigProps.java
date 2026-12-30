/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import io.reliza.model.SystemInfoData.EncProps;
import lombok.Data;

@Data
@ConfigurationProperties(prefix="relizaprops")
public class RelizaConfigProps {
	private String protocol;
	private EncProps encryption;
	private String baseuri;

	private String rejectPendingReleasesRate;
	
	private String installationType;

	/**
	 * Deployment-wide default for the UI home dashboard: APP (the
	 * classic metrics/search dashboard) or BOARDS (agent task boards).
	 * A user's own choice (persisted in browser localStorage) always
	 * wins over this default. Unset/unrecognized resolves to APP.
	 */
	private String defaultDashboard;

	/**
	 * ReARM Pro branding preset (a bundle under branding/saas/ on the classpath). Blank, absent
	 * or "default" means the Reliza branding; resolved by BrandingService.
	 */
	private String brandingPreset;

	/**
	 * TPF-142: the TEA custom domains a global administrator may assign to organizations, a
	 * comma-separated list of bare hostnames (env RELIZAPROP_TEA_CUSTOM_DOMAINS, rendered by the Pro
	 * chart from tea.customDomains). The baseuri host is assignable without being listed. Parsed and
	 * validated once at startup by TeaHostAssignmentService.
	 */
	private String teaCustomDomains;

	/**
	 * FDAW-164 3.1: the instance level of the FDA premarket (preview) switch (env
	 * RELIZAPROP_FDA_PREMARKET_AVAILABLE, helm fdaPremarketAvailable), default false. FDA premarket is offered
	 * to an organization only when this is true and the organization has switched it on
	 * (FdaPremarketSwitchService). Set by whoever deploys the installation; no API writes it.
	 */
	private boolean fdaPremarketAvailable;

	/**
	 * FDAW-168 3.9 (built as FDAW-207): the instance level of the package registry hash lookups and where they go
	 * (env RELIZAPROP_REGISTRYHASHES_*, helm registryHashes). Off by default: no request leaves the installation.
	 * Set by whoever deploys it; no API writes it. Validated at startup by
	 * {@code io.reliza.service.registryhash.RegistryHashService.validateAtStartup} (through {@code RegistryBases.of}),
	 * which fails the start naming the property.
	 */
	private RegistryHashes registryHashes = new RegistryHashes();

	@Data
	public static class RegistryHashes {
		public static final String DEFAULT_NPM_URL = "https://registry.npmjs.org";
		public static final String DEFAULT_PYPI_URL = "https://pypi.org";
		public static final String DEFAULT_PYPI_FILES_URL = "https://files.pythonhosted.org";
		public static final String DEFAULT_MAVEN_URL = "https://repo1.maven.org/maven2";

		private boolean enabled = false;
		private String npmUrl = DEFAULT_NPM_URL;
		private String pypiUrl = DEFAULT_PYPI_URL;
		private String pypiFilesUrl = DEFAULT_PYPI_FILES_URL;
		private String mavenUrl = DEFAULT_MAVEN_URL;
		/** The file cap, bytes: a larger file ends TOO_LARGE. 128 MiB. */
		private long maxFileBytes = 134217728L;
		/** Per registry, per installation. */
		private int requestsPerSecond = 5;
		/** At most this many rows per drain. */
		private int batchSize = 200;
		/** The scheduler's delay between hand-overs of a drain. */
		private Duration fetchDelay = Duration.ofMinutes(1);
		/** One exchange's total deadline (headers and body) for a metadata request. */
		private Duration metadataDeadline = Duration.ofSeconds(30);
		/** One exchange's total deadline (headers and body) for a file. */
		private Duration fileDeadline = Duration.ofMinutes(3);
		/** No new row is taken once this has passed since the drain started. */
		private Duration tickBudget = Duration.ofMinutes(2);
	}
}
