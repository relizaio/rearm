/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.model.dto;

import java.io.Serializable;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.LinkedHashSet;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonAlias;

import io.reliza.common.Utils;
import io.reliza.model.AnalysisState;
import io.reliza.model.NoMatchableComponentsReason;
import io.reliza.model.dto.AnalyticsDtos.VulnViolationsChartDto;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ReleaseMetricsDto implements Cloneable {
	@JsonProperty private Integer critical = 0;
	@JsonProperty private Integer high = 0;
	@JsonProperty private Integer medium = 0;
	@JsonProperty private Integer low = 0;
	@JsonProperty private Integer unassigned = 0;
	@JsonProperty private int kevCount = 0;
	@JsonProperty private Integer vulnerabilities = 0;
	@JsonProperty private Integer vulnerableComponents = 0;
	@JsonProperty private Integer components = 0;
	@JsonProperty private Integer suppressed = 0;
	@JsonProperty private Integer findingsTotal = 0;
	@JsonProperty private Integer findingsAudited = 0;
	@JsonProperty private Integer findingsUnaudited = 0;
	@JsonProperty private Integer inheritedRiskScore = 0;
	@JsonProperty private Integer policyViolationsFail = 0;
	@JsonProperty private Integer policyViolationsWarn = 0;
	@JsonProperty private Integer policyViolationsInfo = 0;
	@JsonProperty private Integer policyViolationsTotal = 0;
	@JsonProperty private Integer policyViolationsAudited = 0;
	@JsonProperty private Integer policyViolationsUnaudited = 0;
	@JsonProperty private Integer policyViolationsSecurityTotal = 0;
	@JsonProperty private Integer policyViolationsSecurityAudited = 0;
	@JsonProperty private Integer policyViolationsSecurityUnaudited = 0;
	@JsonProperty private Integer policyViolationsLicenseTotal = 0;
	@JsonProperty private Integer policyViolationsLicenseAudited = 0;
	@JsonProperty private Integer policyViolationsLicenseUnaudited = 0;
	@JsonProperty private Integer policyViolationsOperationalTotal = 0;
	@JsonProperty private Integer policyViolationsOperationalAudited = 0;
	@JsonProperty private Integer policyViolationsOperationalUnaudited = 0;
	@JsonProperty private Integer weaknesses = 0;
	@JsonProperty private ZonedDateTime lastScanned;
	@JsonProperty private ZonedDateTime firstScanned;
	/** TPF-129: the BOM tally of the last compute; null (no JSON key) on artifacts and on legacy rows. */
	@JsonProperty @JsonInclude(JsonInclude.Include.NON_NULL) private BomScanTally bomScan;
	@JsonProperty private List<ViolationDto> violationDetails = new LinkedList<>();
	@JsonProperty private List<VulnerabilityDto> vulnerabilityDetails = new LinkedList<>();
	@JsonProperty private List<WeaknessDto> weaknessDetails = new LinkedList<>();

	public static enum ViolationType {
		LICENSE,
		SECURITY,
		OPERATIONAL
	}
	
	/** TPF-129: how a release's gathered BOMs stand with the synthetic scan pipeline. */
	public static enum BomScanState {
		/** No BOM artifact gathered at all (the no-BOM anchor's own case). */
		NO_BOMS,
		/** Every gathered BOM is a scan input: scanned, or pending a scan that will come. */
		ALL_SCANNABLE,
		/** Some gathered BOMs carry the not-scannable marker, at least one does not. */
		SOME_NOT_SCANNABLE,
		/** Every gathered BOM carries the marker: the release anchored with nothing to scan. */
		ALL_NOT_SCANNABLE
	}

	public static enum VulnerabilitySeverity {
		CRITICAL,
		HIGH,
		MEDIUM,
		LOW,
		UNASSIGNED
	}

	/**
	 * One source of a finding row. {@code instance} is the instance on which the finding was observed: null in
	 * every document of a release or an artifact, and left out of the JSON when null, so a stored source
	 * without the key reads with a null instance. A call that copies a source copies its instance.
	 */
	public static record FindingSourceDto (UUID artifact, UUID release, UUID variant, AnalysisState analysisState, ZonedDateTime analysisDate,
			@JsonInclude(JsonInclude.Include.NON_NULL) UUID instance) {
		public FindingSourceDto(UUID artifact, UUID release, UUID variant) {
			this(artifact, release, variant, null, null, null);
		}
	}
	
	public static record ViolationDto (String purl, ViolationType type, 
		@JsonProperty("license") @JsonAlias("License") String license,
		String violationDetails, Set<FindingSourceDto> sources, AnalysisState analysisState, ZonedDateTime analysisDate, ZonedDateTime attributedAt) {}
	
	/**
	 * Implements {@link Serializable} because this record is persisted to JSONB
	 * (e.g. {@code FindingChangeEvent.aliases}) via the hypersistence
	 * {@code JsonBinaryType}, which deep-copies JSONB attribute values for
	 * Hibernate dirty-checking and therefore requires every element object to be
	 * Serializable. Without it, the JPA read path throws a JpaSystemException.
	 * Both component types ({@link VulnerabilityAliasType} enum and String) are
	 * themselves serializable; the JSON shape is unchanged.
	 */
	public static record VulnerabilityAliasDto (VulnerabilityAliasType type, String aliasId) implements Serializable {}

	/**
	 * TPF-129: the tally of a release's gathered BOMs, persisted at release metrics.bomScan by the
	 * metrics compute and read by the CEL activation as release.bomScanState, release.scannableBoms,
	 * release.notScannableBoms and release.notScannableReasons. Absent (Java null, no JSON key) on an
	 * artifact's metrics and on a release never computed since it landed. Serializable for the same
	 * reason as {@link VulnerabilityAliasDto} (the JSONB deep copy). The state is derived, not stored:
	 * a record accessor without a get prefix is not a Jackson property. A stored tally without the
	 * reasons list reads with a null list; {@link #reasonsOrEmpty()} is the null-tolerant read.
	 */
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static record BomScanTally(int scannableBoms, int notScannableBoms,
			List<NoMatchableComponentsReason> notScannableReasons) implements Serializable {
		public static final BomScanTally EMPTY = new BomScanTally(0, 0, List.of());

		public BomScanState state() {
			if (scannableBoms + notScannableBoms == 0) return BomScanState.NO_BOMS;
			if (notScannableBoms == 0) return BomScanState.ALL_SCANNABLE;
			if (scannableBoms == 0) return BomScanState.ALL_NOT_SCANNABLE;
			return BomScanState.SOME_NOT_SCANNABLE;
		}

		/** The reasons, an empty list when the stored tally carries none. */
		public List<NoMatchableComponentsReason> reasonsOrEmpty() {
			return null != notScannableReasons ? notScannableReasons : List.of();
		}
	}

	/**
	 * Vulnerability ID types based on OSV schema.
	 * @see <a href="https://ossf.github.io/osv-schema/">OSV Schema</a>
	 */
	public static enum VulnerabilityAliasType {
		CVE,      // CVE-YYYY-NNNNN
		GHSA,     // GHSA-xxxx-xxxx-xxxx
		GO,       // GO-YYYY-NNNN
		PYSEC,    // PYSEC-YYYY-NNN
		RUST,     // RUSTSEC-YYYY-NNNN
		OSV,      // OSV-YYYY-NNN
		DSA,      // DSA-NNNN-N (Debian)
		DLA,      // DLA-NNNN-N (Debian LTS)
		RHSA,     // RHSA-YYYY:NNNN (Red Hat)
		RHBA,     // RHBA-YYYY:NNNN (Red Hat Bug Advisory)
		RHEA,     // RHEA-YYYY:NNNN (Red Hat Enhancement Advisory)
		ALAS,     // ALAS-YYYY-NNNN (Amazon Linux)
		ALAS2,    // ALAS2-YYYY-NNNN (Amazon Linux 2)
		ALPINE,   // ALPINE-CVE-YYYY-NNNN
		CGA,      // CGA-xxxx-xxxx-xxxx (Chainguard)
		MAL,      // MAL-YYYY-NNNN (Malicious packages)
		GSD,      // GSD-YYYY-NNNNN
		OTHER
	}
	
	/**
	 * Determines the VulnerabilityAliasType based on the vulnerability ID format.
	 * @see <a href="https://ossf.github.io/osv-schema/">OSV Schema</a>
	 */
	public static VulnerabilityAliasType detectAliasType(String vulnId) {
		if (vulnId == null || vulnId.isEmpty()) {
			return VulnerabilityAliasType.OTHER;
		}
		
		if (vulnId.startsWith("CVE-")) return VulnerabilityAliasType.CVE;
		if (vulnId.startsWith("GHSA-")) return VulnerabilityAliasType.GHSA;
		if (vulnId.startsWith("GO-")) return VulnerabilityAliasType.GO;
		if (vulnId.startsWith("PYSEC-")) return VulnerabilityAliasType.PYSEC;
		if (vulnId.startsWith("RUSTSEC-")) return VulnerabilityAliasType.RUST;
		if (vulnId.startsWith("OSV-")) return VulnerabilityAliasType.OSV;
		if (vulnId.startsWith("DSA-")) return VulnerabilityAliasType.DSA;
		if (vulnId.startsWith("DLA-")) return VulnerabilityAliasType.DLA;
		if (vulnId.startsWith("RHSA-")) return VulnerabilityAliasType.RHSA;
		if (vulnId.startsWith("RHBA-")) return VulnerabilityAliasType.RHBA;
		if (vulnId.startsWith("RHEA-")) return VulnerabilityAliasType.RHEA;
		if (vulnId.startsWith("ALAS2-")) return VulnerabilityAliasType.ALAS2;
		if (vulnId.startsWith("ALAS-")) return VulnerabilityAliasType.ALAS;
		if (vulnId.startsWith("ALPINE-")) return VulnerabilityAliasType.ALPINE;
		if (vulnId.startsWith("CGA-")) return VulnerabilityAliasType.CGA;
		if (vulnId.startsWith("MAL-")) return VulnerabilityAliasType.MAL;
		if (vulnId.startsWith("GSD-")) return VulnerabilityAliasType.GSD;
		
		return VulnerabilityAliasType.OTHER;
	}

	public static enum SeveritySource {
		NVD,
		GHSA,
		ANALYSIS,
		OTHER
	}

	/**
	 * One source's severity of a finding, stored in release and artifact
	 * metrics. A source a later release adds reads as null here rather than
	 * failing the whole metrics read, so a rollback keeps metrics readable.
	 */
	public static record SeveritySourceDto (
			@JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL) SeveritySource source,
			VulnerabilitySeverity severity) {}

	/**
	 * External reference on a CycloneDX vulnerability (advisory URL, patch link, etc). Mirrors
	 * the shape of {@code org.cyclonedx.model.vulnerability.Vulnerability.Reference} so enrichment
	 * plumbing can round-trip references straight through without a lossy intermediate type.
	 */
	public static record VulnerabilityReferenceDto (String id, String sourceName, String sourceUrl) {}

	/**
	 * Per-vulnerability findings row used throughout the ingestion -> export pipeline.
	 *
	 * <p>The trailing five fields ({@code description}, {@code cwes}, {@code references},
	 * {@code published}, {@code updated}) are nullable enrichment fields; the VDR emitter
	 * populates the corresponding CDX {@link org.cyclonedx.model.vulnerability.Vulnerability}
	 * fields iff they are non-null / non-empty, so callers that don't wire them preserve
	 * existing behavior.
	 *
	 * <p>{@code cwes} carries weakness identifiers as prefixed strings (e.g. {@code "CWE-79"}).
	 * Strings -- not raw integers -- because future taxonomies (CAPEC, CWE-CATEGORY, vendor codes)
	 * may not be numeric, and the rest of the codebase already stores weaknesses prefixed.
	 * The CDX emitter strips the {@code CWE-} prefix and parses to {@link Integer} for
	 * {@code Vulnerability.setCwes(List&lt;Integer&gt;)}; non-numeric / non-{@code CWE-} entries
	 * are silently dropped at emission time.
	 */
	public static record VulnerabilityDto (String purl, String vulnId, VulnerabilitySeverity severity,
		Set<VulnerabilityAliasDto> aliases, Set<FindingSourceDto> sources, Set<SeveritySourceDto> severities, AnalysisState analysisState, ZonedDateTime analysisDate, ZonedDateTime attributedAt,
		String description, Set<String> cwes, Set<VulnerabilityReferenceDto> references, ZonedDateTime published, ZonedDateTime updated,
		Boolean knownExploited) {

		/**
		 * Returns a copy of this finding with {@code knownExploited} replaced. Used by
		 * the metrics-compute path ({@code ReleaseMetricsComputeService}) to stamp the
		 * KEV probe result onto immutable findings before {@code computeMetricsFromFacts}
		 * tallies {@code kevCount}.
		 */
		public VulnerabilityDto withKnownExploited(Boolean knownExploited) {
			return new VulnerabilityDto(purl, vulnId, severity, aliases, sources, severities,
				analysisState, analysisDate, attributedAt, description, cwes, references,
				published, updated, knownExploited);
		}
	}

	/**
	 * We use weaknessDto to store findngs from SARIF parsing
	 */
	public static record WeaknessDto (String cweId, String ruleId, String location,
		String fingerprint, VulnerabilitySeverity severity, Set<FindingSourceDto> sources, AnalysisState analysisState, ZonedDateTime analysisDate, ZonedDateTime attributedAt) {}
	
	@Override
    public ReleaseMetricsDto clone() {
        try {
            ReleaseMetricsDto cloned = (ReleaseMetricsDto) super.clone();
            if (null != this.violationDetails && !this.violationDetails.isEmpty()) {
            	cloned.violationDetails = new LinkedList<>(this.violationDetails);
            } else cloned.violationDetails = new LinkedList<>();
            if (null != this.vulnerabilityDetails && !this.vulnerabilityDetails.isEmpty()) {
            	cloned.vulnerabilityDetails = new LinkedList<>(this.vulnerabilityDetails);
            } else cloned.vulnerabilityDetails = new LinkedList<>();
            if (null != this.weaknessDetails && !this.weaknessDetails.isEmpty()) {
            	cloned.weaknessDetails = new LinkedList<>(this.weaknessDetails);
            } else cloned.weaknessDetails = new LinkedList<>();
            return cloned;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError("Cloning not supported", e);
        }
    }
  
  	@Override
  	public boolean equals(Object obj) {
      if (this == obj) {
          return true;
      }

      if (obj == null || getClass() != obj.getClass()) {
          return false;
      }

      ReleaseMetricsDto otherRmd = (ReleaseMetricsDto) obj;

      // Compare each field using Objects.equals() to handle null values safely
      return Objects.equals(this.critical, otherRmd.critical) &&
             Objects.equals(this.high, otherRmd.high) &&
             Objects.equals(this.medium, otherRmd.medium) &&
             Objects.equals(this.low, otherRmd.low) &&
             Objects.equals(this.unassigned, otherRmd.unassigned) &&
             this.kevCount == otherRmd.kevCount &&
             Objects.equals(this.vulnerabilities, otherRmd.vulnerabilities) &&
             Objects.equals(this.vulnerableComponents, otherRmd.vulnerableComponents) &&
             Objects.equals(this.components, otherRmd.components) &&
             Objects.equals(this.suppressed, otherRmd.suppressed) &&
             Objects.equals(this.findingsTotal, otherRmd.findingsTotal) &&
             Objects.equals(this.findingsAudited, otherRmd.findingsAudited) &&
             Objects.equals(this.findingsUnaudited, otherRmd.findingsUnaudited) &&
             Objects.equals(this.inheritedRiskScore, otherRmd.inheritedRiskScore) &&
             Objects.equals(this.policyViolationsFail, otherRmd.policyViolationsFail) &&
             Objects.equals(this.policyViolationsWarn, otherRmd.policyViolationsWarn) &&
             Objects.equals(this.policyViolationsInfo, otherRmd.policyViolationsInfo) &&
             Objects.equals(this.policyViolationsTotal, otherRmd.policyViolationsTotal) &&
             Objects.equals(this.policyViolationsAudited, otherRmd.policyViolationsAudited) &&
             Objects.equals(this.policyViolationsUnaudited, otherRmd.policyViolationsUnaudited) &&
             Objects.equals(this.policyViolationsSecurityTotal, otherRmd.policyViolationsSecurityTotal) &&
             Objects.equals(this.policyViolationsSecurityAudited, otherRmd.policyViolationsSecurityAudited) &&
             Objects.equals(this.policyViolationsSecurityUnaudited, otherRmd.policyViolationsSecurityUnaudited) &&
             Objects.equals(this.policyViolationsLicenseTotal, otherRmd.policyViolationsLicenseTotal) &&
             Objects.equals(this.policyViolationsLicenseAudited, otherRmd.policyViolationsLicenseAudited) &&
             Objects.equals(this.policyViolationsLicenseUnaudited, otherRmd.policyViolationsLicenseUnaudited) &&
             Objects.equals(this.policyViolationsOperationalTotal, otherRmd.policyViolationsOperationalTotal) &&
             Objects.equals(this.policyViolationsOperationalAudited, otherRmd.policyViolationsOperationalAudited) &&
             Objects.equals(this.policyViolationsOperationalUnaudited, otherRmd.policyViolationsOperationalUnaudited) &&
             detailListEquals(this.vulnerabilityDetails, otherRmd.vulnerabilityDetails) &&
             detailListEquals(this.violationDetails, otherRmd.violationDetails) &&
             detailListEquals(this.weaknessDetails, otherRmd.weaknessDetails) &&
             // firstScanned is included here (unlike lastScanned) because it should stabilize
             // after the initial scan and drives meaningful change detection: a transition from
             // null to a real value (or a shift when a previously-missing artifact is first
             // scanned) must trigger a save.  lastScanned changes on every rescan by design
             // and is therefore excluded to avoid spurious saves.
             Objects.equals(this.firstScanned, otherRmd.firstScanned);
  	}

  	private static <T> boolean detailListEquals(List<T> a, List<T> b) {
  		if (a == b) return true;
  		if (a == null) return b == null || b.isEmpty();
  		if (b == null) return a.isEmpty();
  		if (a.size() != b.size()) return false;
  		return new java.util.HashSet<>(a).equals(new java.util.HashSet<>(b));
  	}
  	
  	@Override
  	public int hashCode() {
  	    return Objects.hash(
  	        critical, high, medium, low, unassigned, kevCount, vulnerabilities,
  	        vulnerableComponents, components, suppressed, findingsTotal,
  	        findingsAudited, findingsUnaudited, inheritedRiskScore,
  	        policyViolationsFail, policyViolationsWarn, policyViolationsInfo,
  	        policyViolationsTotal, policyViolationsAudited,
  	        policyViolationsUnaudited, policyViolationsSecurityTotal,
  	        policyViolationsSecurityAudited, policyViolationsSecurityUnaudited,
  	        policyViolationsLicenseTotal, policyViolationsLicenseAudited,
  	        policyViolationsLicenseUnaudited, policyViolationsOperationalTotal,
  	        policyViolationsOperationalAudited, policyViolationsOperationalUnaudited,
  	        vulnerabilityDetails != null ? new java.util.HashSet<>(vulnerabilityDetails) : null,
  	        violationDetails != null ? new java.util.HashSet<>(violationDetails) : null,
  	        weaknessDetails != null ? new java.util.HashSet<>(weaknessDetails) : null,
  	        firstScanned
  	    );
  	}

  	
  	public void computeMetricsFromFacts () {
		organizeVulnerabilitiesWithAliases();
		deduplicateViolations();
		deduplicateWeaknesses();
  		int operationalViolations = 0;
  		int securityViolations = 0;
  		int licenseViolations = 0;
  		int criticalVulns = 0;
  		int highVulns = 0;
  		int mediumVulns = 0;
  		int lowVulns = 0;
  		int unassignedVulns = 0;
  		int kevVulns = 0;

  		for (var x: violationDetails) {
			// Skip findings with FALSE_POSITIVE, NOT_AFFECTED, or RESOLVED analysis state (non-affecting)
			if (x.analysisState() == AnalysisState.FALSE_POSITIVE
					|| x.analysisState() == AnalysisState.NOT_AFFECTED
					|| x.analysisState() == AnalysisState.RESOLVED) {
				continue;
			}
			switch (x.type()) {
			case SECURITY:
				++securityViolations;
				break;
			case OPERATIONAL:
				++operationalViolations;
				break;
			case LICENSE:
				++licenseViolations;
				break;
			default:
				break;
			}
		}
  		
  		for (var x: vulnerabilityDetails) {
			// Skip findings with FALSE_POSITIVE, NOT_AFFECTED, or RESOLVED analysis state (non-affecting)
			if (x.analysisState() == AnalysisState.FALSE_POSITIVE
					|| x.analysisState() == AnalysisState.NOT_AFFECTED
					|| x.analysisState() == AnalysisState.RESOLVED) {
				continue;
			}
  			if (Boolean.TRUE.equals(x.knownExploited())) {
  				++kevVulns;
  			}
  			switch (x.severity()) {
  			case CRITICAL:
  				++criticalVulns;
  				break;
  			case HIGH:
  				++highVulns;
  				break;
  			case MEDIUM:
  				++mediumVulns;
  				break;
  			case LOW:
  				++lowVulns;
  				break;
  			case UNASSIGNED:
  				++unassignedVulns;
  				break;
  			default:
  				break;
  			}
  		}

		int weaknessCount = 0;
		for (var x: weaknessDetails) {
			// Skip findings with FALSE_POSITIVE, NOT_AFFECTED, or RESOLVED analysis state (non-affecting)
			if (x.analysisState() == AnalysisState.FALSE_POSITIVE
					|| x.analysisState() == AnalysisState.NOT_AFFECTED
					|| x.analysisState() == AnalysisState.RESOLVED) {
				continue;
			}
			++weaknessCount;
			switch (x.severity()) {
			case CRITICAL:
				++criticalVulns;
				break;
			case HIGH:
				++highVulns;
				break;
			case MEDIUM:
				++mediumVulns;
				break;
			case LOW:
				++lowVulns;
				break;
			case UNASSIGNED:
				++unassignedVulns;
				break;
			default:
				break;
			}
		}
  		
  		this.critical = criticalVulns;
  		this.high = highVulns;
  		this.medium = mediumVulns;
  		this.low = lowVulns;
  		this.unassigned = unassignedVulns;
  		this.kevCount = kevVulns;

  		this.policyViolationsSecurityTotal = securityViolations;
  		this.policyViolationsLicenseTotal = licenseViolations;
  		this.policyViolationsOperationalTotal = operationalViolations;
  		this.policyViolationsTotal = securityViolations + licenseViolations + operationalViolations;
  		
  		this.vulnerabilities = criticalVulns + highVulns + mediumVulns + lowVulns + unassignedVulns;
  		this.weaknesses = weaknessCount;

		if (null == this.lastScanned) this.lastScanned = ZonedDateTime.now();
  	}
  	
	public void mergeWithByContent(ReleaseMetricsDto otherRmd) {
		if (null == this.violationDetails) this.violationDetails = new LinkedList<>();
		if (null == this.vulnerabilityDetails) this.vulnerabilityDetails = new LinkedList<>();
		if (null == this.weaknessDetails) this.weaknessDetails = new LinkedList<>();
		
	    if (otherRmd != null) {
	    	this.violationDetails = mergeViolationDtos(this.violationDetails, otherRmd.violationDetails);
	    	this.vulnerabilityDetails = mergeVulnerabilityDtos(this.vulnerabilityDetails, otherRmd.vulnerabilityDetails);
	    	this.weaknessDetails = mergeWeaknessDtos(this.weaknessDetails, otherRmd.weaknessDetails);
	    	// Update lastScanned to max of both DTOs
	    	if (otherRmd.getLastScanned() != null) {
	    		if (this.lastScanned == null || otherRmd.getLastScanned().isAfter(this.lastScanned)) {
	    			this.lastScanned = otherRmd.getLastScanned();
	    		}
	    	}
	    	// Update firstScanned to max of both DTOs (all artifacts must be scanned)
	    	if (otherRmd.getFirstScanned() != null) {
	    		if (this.firstScanned == null || otherRmd.getFirstScanned().isAfter(this.firstScanned)) {
	    			this.firstScanned = otherRmd.getFirstScanned();
	    		}
	    	}
	    	this.computeMetricsFromFacts();
	    }
	}
	
	/**
	 * Updates findings from a new source (e.g., Dependency Track) while preserving attributedAt dates.
	 * The new source is authoritative - findings not in the new source are removed.
	 * For findings that exist in both, the earlier attributedAt date is preserved.
	 * @param newMetrics The new metrics from the authoritative source
	 */
	public void updateFromAuthoritativeSource(ReleaseMetricsDto newMetrics) {
		if (newMetrics == null) {
			return;
		}
		
		// Update vulnerabilities - only keep those in newMetrics, preserve earlier attributedAt
		if (newMetrics.getVulnerabilityDetails() != null) {
			Map<String, VulnerabilityDto> existingVulnMap = new HashMap<>();
			if (this.vulnerabilityDetails != null) {
				for (VulnerabilityDto vuln : this.vulnerabilityDetails) {
					String key = getVulnerabilityKey(vuln);
					existingVulnMap.put(key, vuln);
				}
			}
			
			List<VulnerabilityDto> updatedVulnerabilities = new ArrayList<>();
			for (VulnerabilityDto newVuln : newMetrics.getVulnerabilityDetails()) {
				String key = getVulnerabilityKey(newVuln);
				VulnerabilityDto existing = existingVulnMap.get(key);
				
				if (existing != null) {
					// Preserve earlier attributedAt date
					ZonedDateTime earlierDate = selectEarlierDate(existing.attributedAt(), newVuln.attributedAt());
					updatedVulnerabilities.add(new VulnerabilityDto(
						newVuln.purl(), newVuln.vulnId(), newVuln.severity(), newVuln.aliases(),
						newVuln.sources(), newVuln.severities(), newVuln.analysisState(), newVuln.analysisDate(), earlierDate,
						newVuln.description(), newVuln.cwes(), newVuln.references(), newVuln.published(), newVuln.updated(),
						newVuln.knownExploited()
					));
				} else {
					// New vulnerability - use as-is
					updatedVulnerabilities.add(newVuln);
				}
			}
			this.vulnerabilityDetails = updatedVulnerabilities;
		} else {
			this.vulnerabilityDetails = null;
		}
		
		// Update violations - only keep those in newMetrics, preserve earlier attributedAt
		if (newMetrics.getViolationDetails() != null) {
			Map<String, ViolationDto> existingViolationMap = new HashMap<>();
			if (this.violationDetails != null) {
				for (ViolationDto violation : this.violationDetails) {
					String key = getViolationKey(violation);
					existingViolationMap.put(key, violation);
				}
			}
			
			List<ViolationDto> updatedViolations = new ArrayList<>();
			for (ViolationDto newViolation : newMetrics.getViolationDetails()) {
				String key = getViolationKey(newViolation);
				ViolationDto existing = existingViolationMap.get(key);
				
				if (existing != null) {
					// Preserve earlier attributedAt date
					ZonedDateTime earlierDate = selectEarlierDate(existing.attributedAt(), newViolation.attributedAt());
					updatedViolations.add(new ViolationDto(
						newViolation.purl(), newViolation.type(), newViolation.license(), newViolation.violationDetails(),
						newViolation.sources(), newViolation.analysisState(), newViolation.analysisDate(), earlierDate
					));
				} else {
					// New violation - use as-is
					updatedViolations.add(newViolation);
				}
			}
			this.violationDetails = updatedViolations;
		} else {
			this.violationDetails = null;
		}
		
		// Update weaknesses - only keep those in newMetrics, preserve earlier attributedAt
		if (newMetrics.getWeaknessDetails() != null) {
			Map<String, WeaknessDto> existingWeaknessMap = new HashMap<>();
			if (this.weaknessDetails != null) {
				for (WeaknessDto weakness : this.weaknessDetails) {
					String key = weakness.fingerprint();
					if (key != null) {
						existingWeaknessMap.put(key, weakness);
					}
				}
			}
			
			List<WeaknessDto> updatedWeaknesses = new ArrayList<>();
			for (WeaknessDto newWeakness : newMetrics.getWeaknessDetails()) {
				String key = newWeakness.fingerprint();
				WeaknessDto existing = (key != null) ? existingWeaknessMap.get(key) : null;
				
				if (existing != null) {
					// Preserve earlier attributedAt date
					ZonedDateTime earlierDate = selectEarlierDate(existing.attributedAt(), newWeakness.attributedAt());
					updatedWeaknesses.add(new WeaknessDto(
						newWeakness.cweId(), newWeakness.ruleId(), newWeakness.location(), newWeakness.fingerprint(),
						newWeakness.severity(), newWeakness.sources(), newWeakness.analysisState(), newWeakness.analysisDate(), earlierDate
					));
				} else {
					// New weakness - use as-is
					updatedWeaknesses.add(newWeakness);
				}
			}
			this.weaknessDetails = updatedWeaknesses;
		} else {
			this.weaknessDetails = null;
		}
		
		// Recompute metrics from the updated facts
		this.computeMetricsFromFacts();
	}
	
	/**
	 * Sets attributedAt to the given fallback date for all findings that don't have it set.
	 * This is used for artifact-level rollup where existing artifacts without attributedAt
	 * should use the artifact creation date as the fallback.
	 * @param fallbackDate The date to use for findings without attributedAt (typically artifact creation date)
	 */
	public void setAttributedAtFallback(ZonedDateTime fallbackDate) {
		if (fallbackDate == null) {
			return;
		}
		
		// Set attributedAt for vulnerabilities that don't have it
		if (vulnerabilityDetails != null) {
			List<VulnerabilityDto> updatedVulnerabilities = new ArrayList<>();
			for (VulnerabilityDto vuln : vulnerabilityDetails) {
				if (vuln.attributedAt() == null) {
					// description / cwes / references / published / updated
					// migrated to rearm.vulnerability_records (V33); drop any
					// legacy per-finding values rather than carry them forward
					// into newly written metrics.
					updatedVulnerabilities.add(new VulnerabilityDto(
						vuln.purl(), vuln.vulnId(), vuln.severity(), vuln.aliases(),
						vuln.sources(), vuln.severities(), vuln.analysisState(), vuln.analysisDate(), fallbackDate,
						null, null, null, null, null,
						vuln.knownExploited()
					));
				} else {
					updatedVulnerabilities.add(vuln);
				}
			}
			this.vulnerabilityDetails = updatedVulnerabilities;
		}
		
		// Set attributedAt for violations that don't have it
		if (violationDetails != null) {
			List<ViolationDto> updatedViolations = new ArrayList<>();
			for (ViolationDto violation : violationDetails) {
				if (violation.attributedAt() == null) {
					updatedViolations.add(new ViolationDto(
						violation.purl(), violation.type(), violation.license(), violation.violationDetails(),
						violation.sources(), violation.analysisState(), violation.analysisDate(), fallbackDate
					));
				} else {
					updatedViolations.add(violation);
				}
			}
			this.violationDetails = updatedViolations;
		}
		
		// Set attributedAt for weaknesses that don't have it
		if (weaknessDetails != null) {
			List<WeaknessDto> updatedWeaknesses = new ArrayList<>();
			for (WeaknessDto weakness : weaknessDetails) {
				if (weakness.attributedAt() == null) {
					updatedWeaknesses.add(new WeaknessDto(
						weakness.cweId(), weakness.ruleId(), weakness.location(), weakness.fingerprint(),
						weakness.severity(), weakness.sources(), weakness.analysisState(), weakness.analysisDate(), fallbackDate
					));
				} else {
					updatedWeaknesses.add(weakness);
				}
			}
			this.weaknessDetails = updatedWeaknesses;
		}
	}

	/**
	 * Raises any finding's attributedAt to {@code floor} when it is earlier. A finding cannot be
	 * attributed to an entity before the entity existed -- but the synthetic-DTrack pipeline stamps
	 * findings with the BUCKET's scan time (one bucket serves the whole org), so an artifact or
	 * release created after that scan would otherwise inherit an attribution that predates it.
	 * Callers pass the owning entity's creation date (artifact createdDate at the DTI write, release
	 * createdDate at the release-metrics assembly). Null attributedAt is left for
	 * {@link #setAttributedAtFallback}.
	 */
	public void clampAttributedAtFloor(ZonedDateTime floor) {
		if (floor == null) {
			return;
		}

		if (vulnerabilityDetails != null) {
			List<VulnerabilityDto> updatedVulnerabilities = new ArrayList<>();
			for (VulnerabilityDto vuln : vulnerabilityDetails) {
				if (vuln.attributedAt() != null && vuln.attributedAt().isBefore(floor)) {
					updatedVulnerabilities.add(new VulnerabilityDto(
						vuln.purl(), vuln.vulnId(), vuln.severity(), vuln.aliases(),
						vuln.sources(), vuln.severities(), vuln.analysisState(), vuln.analysisDate(), floor,
						vuln.description(), vuln.cwes(), vuln.references(), vuln.published(), vuln.updated(),
						vuln.knownExploited()
					));
				} else {
					updatedVulnerabilities.add(vuln);
				}
			}
			this.vulnerabilityDetails = updatedVulnerabilities;
		}

		if (violationDetails != null) {
			List<ViolationDto> updatedViolations = new ArrayList<>();
			for (ViolationDto violation : violationDetails) {
				if (violation.attributedAt() != null && violation.attributedAt().isBefore(floor)) {
					updatedViolations.add(new ViolationDto(
						violation.purl(), violation.type(), violation.license(), violation.violationDetails(),
						violation.sources(), violation.analysisState(), violation.analysisDate(), floor
					));
				} else {
					updatedViolations.add(violation);
				}
			}
			this.violationDetails = updatedViolations;
		}

		if (weaknessDetails != null) {
			List<WeaknessDto> updatedWeaknesses = new ArrayList<>();
			for (WeaknessDto weakness : weaknessDetails) {
				if (weakness.attributedAt() != null && weakness.attributedAt().isBefore(floor)) {
					updatedWeaknesses.add(new WeaknessDto(
						weakness.cweId(), weakness.ruleId(), weakness.location(), weakness.fingerprint(),
						weakness.severity(), weakness.sources(), weakness.analysisState(), weakness.analysisDate(), floor
					));
				} else {
					updatedWeaknesses.add(weakness);
				}
			}
			this.weaknessDetails = updatedWeaknesses;
		}
	}

	public void enrichSourcesWithRelease(UUID releaseUuid) {
		if (releaseUuid == null) {
			return;
		}
		
		// Enrich vulnerability sources with release UUID
		if (vulnerabilityDetails != null) {
			List<VulnerabilityDto> enrichedVulnerabilities = new ArrayList<>();
			for (VulnerabilityDto vuln : vulnerabilityDetails) {
				Set<FindingSourceDto> updatedSources = new LinkedHashSet<>();
				if (vuln.sources() != null && !vuln.sources().isEmpty()) {
					for (FindingSourceDto existingSource : vuln.sources()) {
						// If source is missing release UUID, enrich it with analysis state
						if (existingSource.release() == null) {
							updatedSources.add(new FindingSourceDto(existingSource.artifact(), releaseUuid, existingSource.variant(), vuln.analysisState(), vuln.analysisDate(), existingSource.instance()));
						} 
						// If source has different release UUID, keep original and add new one with analysis state
						else if (!releaseUuid.equals(existingSource.release())) {
							updatedSources.add(existingSource);
							updatedSources.add(new FindingSourceDto(null, releaseUuid, null, vuln.analysisState(), vuln.analysisDate(), null));
						}
						// If source already has matching release UUID, update with analysis state if not set
						else {
							if (existingSource.analysisState() == null && vuln.analysisState() != null) {
								updatedSources.add(new FindingSourceDto(existingSource.artifact(), existingSource.release(), existingSource.variant(), vuln.analysisState(), vuln.analysisDate(), existingSource.instance()));
							} else {
								updatedSources.add(existingSource);
							}
						}
					}
				} else {
					// Sources is null or empty - add a new source with release UUID and analysis state
					updatedSources.add(new FindingSourceDto(null, releaseUuid, null, vuln.analysisState(), vuln.analysisDate(), null));
				}
				
				VulnerabilityDto enrichedVuln = new VulnerabilityDto(
					vuln.purl(),
					vuln.vulnId(),
					vuln.severity(),
					vuln.aliases(),
					updatedSources,
					vuln.severities(),
					vuln.analysisState(),
					vuln.analysisDate(),
					vuln.attributedAt(),
					// description / cwes / references / published / updated -> vulnerability_records
					null, null, null, null, null,
					vuln.knownExploited()
				);
				enrichedVulnerabilities.add(enrichedVuln);
			}
			this.vulnerabilityDetails = enrichedVulnerabilities;
		}
		
		// Enrich violation sources with release UUID
		if (violationDetails != null) {
			List<ViolationDto> enrichedViolations = new ArrayList<>();
			for (ViolationDto violation : violationDetails) {
				Set<FindingSourceDto> updatedSources = new LinkedHashSet<>();
				if (violation.sources() != null && !violation.sources().isEmpty()) {
					for (FindingSourceDto existingSource : violation.sources()) {
						// If source is missing release UUID, enrich it with analysis state
						if (existingSource.release() == null) {
							updatedSources.add(new FindingSourceDto(existingSource.artifact(), releaseUuid, existingSource.variant(), violation.analysisState(), violation.analysisDate(), existingSource.instance()));
						} 
						// If source has different release UUID, keep original and add new one with analysis state
						else if (!releaseUuid.equals(existingSource.release())) {
							updatedSources.add(existingSource);
							updatedSources.add(new FindingSourceDto(null, releaseUuid, null, violation.analysisState(), violation.analysisDate(), null));
						}
						// If source already has matching release UUID, update with analysis state if not set
						else {
							if (existingSource.analysisState() == null && violation.analysisState() != null) {
								updatedSources.add(new FindingSourceDto(existingSource.artifact(), existingSource.release(), existingSource.variant(), violation.analysisState(), violation.analysisDate(), existingSource.instance()));
							} else {
								updatedSources.add(existingSource);
							}
						}
					}
				} else {
					// Sources is null or empty - add a new source with release UUID and analysis state
					updatedSources.add(new FindingSourceDto(null, releaseUuid, null, violation.analysisState(), violation.analysisDate(), null));
				}
				
				ViolationDto enrichedViolation = new ViolationDto(
					violation.purl(), 
					violation.type(), 
					violation.license(), 
					violation.violationDetails(), 
					updatedSources,
					violation.analysisState(),
					violation.analysisDate(),
					violation.attributedAt()
				);
				enrichedViolations.add(enrichedViolation);
			}
			this.violationDetails = enrichedViolations;
		}
		
		// Enrich weakness sources with release UUID
		if (weaknessDetails != null) {
			List<WeaknessDto> enrichedWeaknesses = new ArrayList<>();
			for (WeaknessDto weakness : weaknessDetails) {
				Set<FindingSourceDto> updatedSources = new LinkedHashSet<>();
				if (weakness.sources() != null && !weakness.sources().isEmpty()) {
					for (FindingSourceDto existingSource : weakness.sources()) {
						// If source is missing release UUID, enrich it with analysis state
						if (existingSource.release() == null) {
							updatedSources.add(new FindingSourceDto(existingSource.artifact(), releaseUuid, existingSource.variant(), weakness.analysisState(), weakness.analysisDate(), existingSource.instance()));
						} 
						// If source has different release UUID, keep original and add new one with analysis state
						else if (!releaseUuid.equals(existingSource.release())) {
							updatedSources.add(existingSource);
							updatedSources.add(new FindingSourceDto(null, releaseUuid, null, weakness.analysisState(), weakness.analysisDate(), null));
						}
						// If source already has matching release UUID, update with analysis state if not set
						else {
							if (existingSource.analysisState() == null && weakness.analysisState() != null) {
								updatedSources.add(new FindingSourceDto(existingSource.artifact(), existingSource.release(), existingSource.variant(), weakness.analysisState(), weakness.analysisDate(), existingSource.instance()));
							} else {
								updatedSources.add(existingSource);
							}
						}
					}
				} else {
					// Sources is null or empty - add a new source with release UUID and analysis state
					updatedSources.add(new FindingSourceDto(null, releaseUuid, null, weakness.analysisState(), weakness.analysisDate(), null));
				}
				
				WeaknessDto enrichedWeakness = new WeaknessDto(
					weakness.cweId(), 
					weakness.ruleId(), 
					weakness.location(), 
					weakness.fingerprint(), 
					weakness.severity(), 
					updatedSources,
					weakness.analysisState(),
					weakness.analysisDate(),
					weakness.attributedAt()
				);
				enrichedWeaknesses.add(enrichedWeakness);
			}
			this.weaknessDetails = enrichedWeaknesses;
		}
	}
	
	private String getVulnKey (VulnerabilityDto vulnDto) {
		// "|" separator keeps the purl/vulnId boundary unambiguous now that the
		// qualifier-free identity strips the trailing qualifier that previously
		// delimited the two segments. See Utils.purlIdentity for why qualifiers
		// are stripped (bare vs qualifier-bearing purls name the same package).
		return Utils.purlIdentity(vulnDto.purl) + "|" + vulnDto.vulnId;
	}
	
	private List<VulnerabilityDto> mergeVulnerabilityDtos(List<VulnerabilityDto> list1, List<VulnerabilityDto> list2) {
		Map<String, VulnerabilityDto> vulnMap = new LinkedHashMap<>(list1.stream()
				.collect(Collectors.toMap(x -> getVulnKey(x), Function.identity())));
		list2.forEach(x -> {
			String xKey = getVulnKey(x);
			if (vulnMap.containsKey(xKey)) {
				// Merge sources, aliases, and severities when vulnerability already exists
				VulnerabilityDto existing = vulnMap.get(xKey);
				
				// Handle null-safe merging of sources
				Set<FindingSourceDto> combinedSources = new LinkedHashSet<>();
				if (existing.sources() != null) {
					combinedSources.addAll(existing.sources());
				}
				if (x.sources() != null) {
					combinedSources.addAll(x.sources());
				}
				
				// Handle null-safe merging of aliases
				Set<VulnerabilityAliasDto> combinedAliases = new LinkedHashSet<>();
				if (existing.aliases() != null) {
					combinedAliases.addAll(existing.aliases());
				}
				if (x.aliases() != null) {
					combinedAliases.addAll(x.aliases());
				}
				
				// Handle null-safe merging of severities
				Set<SeveritySourceDto> combinedSeverities = new LinkedHashSet<>();
				if (existing.severities() != null) {
					combinedSeverities.addAll(existing.severities());
				}
				if (x.severities() != null) {
					combinedSeverities.addAll(x.severities());
				}
				
				// Recalculate severity from combined severities to ensure consistency
				VulnerabilitySeverity bestSeverity = !combinedSeverities.isEmpty()
						? selectBestSeverity(combinedSeverities)
						: existing.severity();

				// description / cwes / references / published / updated migrated to
				// rearm.vulnerability_records (V33); per-artifact union of those
				// fields is no longer needed -- the canonical row in the new table
				// already merges across upstream feeds.
				VulnerabilityDto merged = new VulnerabilityDto(
					existing.purl(),
					existing.vulnId(),
					bestSeverity,
					combinedAliases,
					combinedSources,
					combinedSeverities,
					existing.analysisState(),
					existing.analysisDate(),
					selectEarlierDate(existing.attributedAt(), x.attributedAt()),
					null, null, null, null, null,
					mergeKnownExploited(existing.knownExploited(), x.knownExploited())
				);
				vulnMap.put(xKey, merged);
			} else {
				vulnMap.put(xKey, x);
			}
		});
		return new LinkedList<>(vulnMap.values());
	}

	/**
	 * OR-merge of the KEV flag across two alias-equivalent / same-key findings:
	 * once any contributing finding is KEV-listed the merged finding is KEV.
	 * Returns null only when both inputs are null (probe never ran), so a null
	 * stays a "not yet stamped" sentinel rather than a false negative.
	 */
	private static Boolean mergeKnownExploited(Boolean a, Boolean b) {
		if (Boolean.TRUE.equals(a) || Boolean.TRUE.equals(b)) return Boolean.TRUE;
		if (a == null && b == null) return null;
		return Boolean.FALSE;
	}

	private String getViolationKey (ViolationDto violationDto) {
		return Utils.purlIdentity(violationDto.purl()) + (violationDto.type() != null ? violationDto.type().name() : "");
	}

	private String getVulnerabilityKey(VulnerabilityDto vuln) {
		return Utils.purlIdentity(vuln.purl()) + "|" + vuln.vulnId();
	}
	
	private List<ViolationDto> mergeViolationDtos(List<ViolationDto> list1, List<ViolationDto> list2) {
		Map<String, ViolationDto> violationMap = new LinkedHashMap<>(list1.stream()
				.collect(Collectors.toMap(x -> getViolationKey(x), Function.identity())));
		list2.forEach(x -> {
			String xKey = getViolationKey(x);
			if (violationMap.containsKey(xKey)) {
				// Merge sources when violation already exists
				ViolationDto existing = violationMap.get(xKey);
				
				// Handle null-safe merging of sources
				Set<FindingSourceDto> combinedSources = new LinkedHashSet<>();
				if (existing.sources() != null) {
					combinedSources.addAll(existing.sources());
				}
				if (x.sources() != null) {
					combinedSources.addAll(x.sources());
				}
				
				ViolationDto merged = new ViolationDto(
					existing.purl(), 
					existing.type(), 
					existing.license(), 
					existing.violationDetails(), 
					combinedSources,
					existing.analysisState(),
					existing.analysisDate(),
					selectEarlierDate(existing.attributedAt(), x.attributedAt())
				);
				violationMap.put(xKey, merged);
			} else {
				violationMap.put(xKey, x);
			}
		});
		return new LinkedList<>(violationMap.values());
	}

	private List<WeaknessDto> mergeWeaknessDtos(List<WeaknessDto> list1, List<WeaknessDto> list2) {
		Map<String, WeaknessDto> vulnMap = new LinkedHashMap<>(list1.stream()
				.collect(Collectors.toMap(x -> x.fingerprint(), Function.identity())));
		list2.forEach(x -> {
			String xKey = x.fingerprint();
			if (vulnMap.containsKey(xKey)) {
				// Merge sources when weakness already exists
				WeaknessDto existing = vulnMap.get(xKey);
				
				// Handle null-safe merging of sources
				Set<FindingSourceDto> combinedSources = new LinkedHashSet<>();
				if (existing.sources() != null) {
					combinedSources.addAll(existing.sources());
				}
				if (x.sources() != null) {
					combinedSources.addAll(x.sources());
				}
				
				WeaknessDto merged = new WeaknessDto(
					existing.cweId(), 
					existing.ruleId(), 
					existing.location(), 
					existing.fingerprint(), 
					existing.severity(), 
					combinedSources,
					existing.analysisState(),
					existing.analysisDate(),
					selectEarlierDate(existing.attributedAt(), x.attributedAt())
				);
				vulnMap.put(xKey, merged);
			} else {
				vulnMap.put(xKey, x);
			}
		});
		return new LinkedList<>(vulnMap.values());
	}
	
	public void organizeVulnerabilitiesWithAliases() {
		if (vulnerabilityDetails == null || vulnerabilityDetails.isEmpty()) {
			return;
		}
		
		// Create a map to group vulnerabilities by their purl+identifier composite keys
		Map<String, List<VulnerabilityDto>> purlIdToVulnsMap = new LinkedHashMap<>();
		
		// Collect all identifiers for each vulnerability with purl prefix
		for (VulnerabilityDto vuln : vulnerabilityDetails) {
			// qualifier-stripped purl, computed once per finding (parsing is non-trivial),
			// so the same package under bare and qualifier-bearing purls groups together
			String vulnPurlId = Utils.purlIdentity(vuln.purl());
			Set<String> allIds = getAllIdentifiers(vuln);
			for (String id : allIds) {
				String compositeKey = vulnPurlId + "|" + id;
				purlIdToVulnsMap.computeIfAbsent(compositeKey, k -> new ArrayList<>()).add(vuln);
			}
		}
		
		// Find groups of vulnerabilities that share identifiers within the same purl
		Set<VulnerabilityDto> processed = new HashSet<>();
		List<VulnerabilityDto> mergedVulnerabilities = new ArrayList<>();
		
		for (VulnerabilityDto vuln : vulnerabilityDetails) {
			if (processed.contains(vuln)) {
				continue;
			}
			
			// Find all vulnerabilities that should be merged with this one (same purl + shared identifiers)
			Set<VulnerabilityDto> toMerge = new HashSet<>();
			toMerge.add(vuln);
			processed.add(vuln);
			
			// Get all identifiers for current vulnerability
			Set<String> currentIds = getAllIdentifiers(vuln);
			String vulnPurlId = Utils.purlIdentity(vuln.purl());

			// Find all other vulnerabilities that share any identifier within the same purl
			for (String id : currentIds) {
				String compositeKey = vulnPurlId + "|" + id;
				List<VulnerabilityDto> vulnsWithId = purlIdToVulnsMap.get(compositeKey);
				if (vulnsWithId != null) {
					for (VulnerabilityDto otherVuln : vulnsWithId) {
						if (!processed.contains(otherVuln) &&
							Objects.equals(vulnPurlId, Utils.purlIdentity(otherVuln.purl()))) {
							toMerge.add(otherVuln);
							processed.add(otherVuln);
						}
					}
				}
			}
			
			// Merge all vulnerabilities in the group
			VulnerabilityDto merged = mergeVulnerabilityGroup(toMerge);
			mergedVulnerabilities.add(merged);
		}
		
		// Replace the vulnerability list with merged results
		vulnerabilityDetails = mergedVulnerabilities;
	}
	
	private Set<String> getAllIdentifiers(VulnerabilityDto vuln) {
		Set<String> allIds = new HashSet<>();
		
		// Add the main vulnerability ID
		if (vuln.vulnId() != null && !vuln.vulnId().trim().isEmpty()) {
			allIds.add(vuln.vulnId().trim());
			if (vuln.vulnId().trim().startsWith("ALPINE-CVE-")) {
				String nonAlpineId = vuln.vulnId().trim().replaceFirst("ALPINE-", "");
				allIds.add(nonAlpineId);
			}
		}
		
		// Add all alias IDs
		if (vuln.aliases() != null) {
			for (VulnerabilityAliasDto alias : vuln.aliases()) {
				if (alias.aliasId() != null && !alias.aliasId().trim().isEmpty()) {
					allIds.add(alias.aliasId().trim());
				}
			}
		}
		
		return allIds;
	}
	
	private VulnerabilityDto mergeVulnerabilityGroup(Set<VulnerabilityDto> vulnerabilities) {
		if (vulnerabilities.isEmpty()) {
			return null;
		}
		
		// Select the vulnerability to use as the base for analysis state
		// Priority: 1) Has analysisState, 2) CVE- ID, 3) GHSA- ID, 4) Any
		VulnerabilityDto baseVuln = selectBaseVulnerability(vulnerabilities);
		
		if (vulnerabilities.size() == 1) {
			// Even for single vulnerabilities, ensure proper ID prioritization and severity calculation
			VulnerabilityDto singleVuln = vulnerabilities.iterator().next();
			Set<String> allIds = getAllIdentifiers(singleVuln);
			String bestPrimaryId = selectBestPrimaryId(allIds);
			
			// Always recalculate severity from severities array to ensure consistency
			VulnerabilitySeverity bestSeverity = singleVuln.severities() != null && !singleVuln.severities().isEmpty()
					? selectBestSeverity(singleVuln.severities())
					: singleVuln.severity();
			
			// If the current primary ID is already the best, still check for alias cleanup
			if (bestPrimaryId.equals(singleVuln.vulnId())) {
				// Check if any aliases duplicate the primary ID and clean them up
				Set<VulnerabilityAliasDto> cleanedAliases = new HashSet<>();
				if (singleVuln.aliases() != null) {
					for (VulnerabilityAliasDto alias : singleVuln.aliases()) {
						// Only keep aliases that don't duplicate the primary ID
						if (alias.aliasId() != null && !alias.aliasId().trim().equals(bestPrimaryId)) {
							cleanedAliases.add(alias);
						}
					}
				}
				
				// Return with cleaned aliases and recalculated severity if needed
				if (singleVuln.aliases() == null || cleanedAliases.size() != singleVuln.aliases().size() || bestSeverity != singleVuln.severity()) {
					return new VulnerabilityDto(singleVuln.purl(), bestPrimaryId, bestSeverity, cleanedAliases, singleVuln.sources(), singleVuln.severities(), singleVuln.analysisState(), singleVuln.analysisDate(), singleVuln.attributedAt(),
							singleVuln.description(), singleVuln.cwes(), singleVuln.references(), singleVuln.published(), singleVuln.updated(),
							singleVuln.knownExploited());
				} else {
					return singleVuln;
				}
			}
			
			// Otherwise, reorganize with proper primary ID
			Set<VulnerabilityAliasDto> finalAliases = new HashSet<>();
			for (String id : allIds) {
				if (!id.equals(bestPrimaryId)) {
					finalAliases.add(new VulnerabilityAliasDto(detectAliasType(id), id));
				}
			}
			
			return new VulnerabilityDto(singleVuln.purl(), bestPrimaryId, bestSeverity, finalAliases, singleVuln.sources(), singleVuln.severities(), singleVuln.analysisState(), singleVuln.analysisDate(), singleVuln.attributedAt(),
					singleVuln.description(), singleVuln.cwes(), singleVuln.references(), singleVuln.published(), singleVuln.updated(),
					singleVuln.knownExploited());
		}
		
		// Collect all unique identifiers and find the best primary ID (CVE preferred)
		Set<String> allIds = new HashSet<>();
		Set<FindingSourceDto> allSources = new HashSet<>();
		
		// Use the base vulnerability's purl
		String purl = baseVuln.purl();
		
		// Collect all data from all vulnerabilities
		for (VulnerabilityDto vuln : vulnerabilities) {
			// Collect main ID
			if (vuln.vulnId() != null && !vuln.vulnId().trim().isEmpty()) {
				allIds.add(vuln.vulnId().trim());
			}
			
			// Collect aliases
			if (vuln.aliases() != null) {
				for (VulnerabilityAliasDto alias : vuln.aliases()) {
					if (alias.aliasId() != null && !alias.aliasId().trim().isEmpty()) {
						allIds.add(alias.aliasId().trim());
					}
				}
			}
			
			// Collect sources
			if (vuln.sources() != null) {
				allSources.addAll(vuln.sources());
			}
		}
		
		// Find the best primary ID (CVE preferred over GHSA)
		String primaryId = selectBestPrimaryId(allIds);
		
		// Create aliases set excluding the primary ID
		Set<VulnerabilityAliasDto> finalAliases = new HashSet<>();
		for (String id : allIds) {
			if (!id.equals(primaryId)) {
				finalAliases.add(new VulnerabilityAliasDto(detectAliasType(id), id));
			}
		}
		
		// Collect all severities and determine the best primary severity
		Set<SeveritySourceDto> allSeverities = new LinkedHashSet<>();
		for (VulnerabilityDto vuln : vulnerabilities) {
			if (vuln.severities() != null) {
				allSeverities.addAll(vuln.severities());
			}
		}
		
		// Determine the best severity based on source priority
		VulnerabilitySeverity bestSeverity = selectBestSeverity(allSeverities);
		
		// Use analysis state and date from the selected base vulnerability
		// Select earliest attributedAt from all merged vulnerabilities
		ZonedDateTime earliestAttributedAt = null;
		Boolean mergedKnownExploited = null;
		for (VulnerabilityDto vuln : vulnerabilities) {
			earliestAttributedAt = selectEarlierDate(earliestAttributedAt, vuln.attributedAt());
			mergedKnownExploited = mergeKnownExploited(mergedKnownExploited, vuln.knownExploited());
		}

		// description / cwes / references / published / updated migrated to
		// rearm.vulnerability_records (V33). No need to union them across
		// alias-equivalent vulns here -- the canonical row in the new table
		// already merges across sources by primaryVulnId / aliases.
		return new VulnerabilityDto(purl, primaryId, bestSeverity, finalAliases, allSources, allSeverities, baseVuln.analysisState(), baseVuln.analysisDate(), earliestAttributedAt,
				null, null, null, null, null, mergedKnownExploited);
	}
	
	/**
	 * Select the base vulnerability to preserve analysis state from.
	 * Priority: 1) Has analysisState (audited), 2) CVE- ID, 3) GHSA- ID, 4) First one
	 */
	private VulnerabilityDto selectBaseVulnerability(Set<VulnerabilityDto> vulnerabilities) {
		VulnerabilityDto withAnalysis = null;
		VulnerabilityDto withCve = null;
		VulnerabilityDto withGhsa = null;
		VulnerabilityDto first = null;
		
		for (VulnerabilityDto vuln : vulnerabilities) {
			if (first == null) {
				first = vuln;
			}
			
			// Priority 1: Has analysis state
			if (vuln.analysisState() != null) {
				if (withAnalysis == null) {
					withAnalysis = vuln;
				}
			}
			
			// Priority 2: CVE ID
			if (vuln.vulnId() != null && vuln.vulnId().startsWith("CVE-")) {
				if (withCve == null) {
					withCve = vuln;
				}
			}
			
			// Priority 3: GHSA ID
			if (vuln.vulnId() != null && vuln.vulnId().startsWith("GHSA-")) {
				if (withGhsa == null) {
					withGhsa = vuln;
				}
			}
		}
		
		// Return in priority order
		if (withAnalysis != null) {
			return withAnalysis;
		}
		if (withCve != null) {
			return withCve;
		}
		if (withGhsa != null) {
			return withGhsa;
		}
		return first;
	}
	
	private String selectBestPrimaryId(Set<String> allIds) {
		// Prefer CVE IDs over GHSA IDs
		for (String id : allIds) {
			if (id.startsWith("CVE-")) {
				return id;
			}
		}
		
		// If no CVE found, return the first GHSA or any other ID
		for (String id : allIds) {
			if (id.startsWith("GHSA-")) {
				return id;
			}
		}
		
		// Return any available ID if neither CVE nor GHSA found
		return allIds.iterator().next();
	}
	
	private VulnerabilitySeverity selectBestSeverity(Set<SeveritySourceDto> severities) {
		if (severities == null || severities.isEmpty()) {
			return VulnerabilitySeverity.UNASSIGNED;
		}
		
		// Priority order: ANALYSIS > NVD (if not UNASSIGNED) > GHSA > NVD (even if UNASSIGNED) > OTHER
		// First, look for ANALYSIS severity (from VulnAnalysis)
		for (SeveritySourceDto severityDto : severities) {
			if (severityDto.source() == SeveritySource.ANALYSIS) {
				return severityDto.severity();
			}
		}
		
		// Look for NVD severity (prefer if not UNASSIGNED)
		VulnerabilitySeverity nvdSeverity = null;
		for (SeveritySourceDto severityDto : severities) {
			if (severityDto.source() == SeveritySource.NVD) {
				nvdSeverity = severityDto.severity();
				if (nvdSeverity != VulnerabilitySeverity.UNASSIGNED) {
					return nvdSeverity;
				}
				break;
			}
		}
		
		// If NVD is UNASSIGNED or not found, look for GHSA severity
		for (SeveritySourceDto severityDto : severities) {
			if (severityDto.source() == SeveritySource.GHSA) {
				return severityDto.severity();
			}
		}
		
		// If GHSA not found and NVD was UNASSIGNED, return NVD UNASSIGNED
		if (nvdSeverity != null) {
			return nvdSeverity;
		}
		
		// If no ANALYSIS, NVD or GHSA found, use OTHER or any available
		for (SeveritySourceDto severityDto : severities) {
			if (severityDto.source() == SeveritySource.OTHER) {
				return severityDto.severity();
			}
		}
		
		// Fallback to first available severity
		return severities.iterator().next().severity();
	}
	
	/**
	 * Selects the earlier of two dates. If both are present, returns the earlier one.
	 * If only one is present, returns that one. If both are null, returns null.
	 */
	private ZonedDateTime selectEarlierDate(ZonedDateTime date1, ZonedDateTime date2) {
		if (date1 == null) {
			return date2;
		}
		if (date2 == null) {
			return date1;
		}
		return date1.isBefore(date2) ? date1 : date2;
	}
  
	public void mergeWithByMetrics(ReleaseMetricsDto otherRmd) {
	    if (otherRmd != null) {
	    	this.critical += otherRmd.critical != null ? otherRmd.critical : 0;
		    this.high += otherRmd.high != null ? otherRmd.high : 0;
		    this.medium += otherRmd.medium != null ? otherRmd.medium : 0;
		    this.low += otherRmd.low != null ? otherRmd.low : 0;
		    this.unassigned += otherRmd.unassigned != null ? otherRmd.unassigned : 0;
		    this.vulnerabilities += otherRmd.vulnerabilities != null ? otherRmd.vulnerabilities : 0;
		    this.vulnerableComponents += otherRmd.vulnerableComponents != null ? otherRmd.vulnerableComponents : 0;
		    this.components += otherRmd.components != null ? otherRmd.components : 0;
		    this.suppressed += otherRmd.suppressed != null ? otherRmd.suppressed : 0;
		    this.findingsTotal += otherRmd.findingsTotal != null ? otherRmd.findingsTotal : 0;
		    this.findingsAudited += otherRmd.findingsAudited != null ? otherRmd.findingsAudited : 0;
		    this.findingsUnaudited += otherRmd.findingsUnaudited != null ? otherRmd.findingsUnaudited : 0;
		    this.inheritedRiskScore += otherRmd.inheritedRiskScore != null ? otherRmd.inheritedRiskScore : 0;
		    this.policyViolationsFail += otherRmd.policyViolationsFail != null ? otherRmd.policyViolationsFail : 0;
		    this.policyViolationsWarn += otherRmd.policyViolationsWarn != null ? otherRmd.policyViolationsWarn : 0;
		    this.policyViolationsInfo += otherRmd.policyViolationsInfo != null ? otherRmd.policyViolationsInfo : 0;
		    this.policyViolationsTotal += otherRmd.policyViolationsTotal != null ? otherRmd.policyViolationsTotal : 0;
		    this.policyViolationsAudited += otherRmd.policyViolationsAudited != null ? otherRmd.policyViolationsAudited : 0;
		    this.policyViolationsUnaudited += otherRmd.policyViolationsUnaudited != null ? otherRmd.policyViolationsUnaudited : 0;
		    this.policyViolationsSecurityTotal += otherRmd.policyViolationsSecurityTotal != null ? otherRmd.policyViolationsSecurityTotal : 0;
		    this.policyViolationsSecurityAudited += otherRmd.policyViolationsSecurityAudited != null ? otherRmd.policyViolationsSecurityAudited : 0;
		    this.policyViolationsSecurityUnaudited += otherRmd.policyViolationsSecurityUnaudited != null ? otherRmd.policyViolationsSecurityUnaudited : 0;
		    this.policyViolationsLicenseTotal += otherRmd.policyViolationsLicenseTotal != null ? otherRmd.policyViolationsLicenseTotal : 0;
		    this.policyViolationsLicenseAudited += otherRmd.policyViolationsLicenseAudited != null ? otherRmd.policyViolationsLicenseAudited : 0;
		    this.policyViolationsLicenseUnaudited += otherRmd.policyViolationsLicenseUnaudited != null ? otherRmd.policyViolationsLicenseUnaudited : 0;
		    this.policyViolationsOperationalTotal += otherRmd.policyViolationsOperationalTotal != null ? otherRmd.policyViolationsOperationalTotal : 0;
		    this.policyViolationsOperationalAudited += otherRmd.policyViolationsOperationalAudited != null ? otherRmd.policyViolationsOperationalAudited : 0;
		    this.policyViolationsOperationalUnaudited += otherRmd.policyViolationsOperationalUnaudited != null ? otherRmd.policyViolationsOperationalUnaudited : 0;
	    }
	}
	
	/**
	 * Deduplicate violations by purl+type composite key
	 */
	public void deduplicateViolations() {
		if (violationDetails == null || violationDetails.isEmpty()) {
			return;
		}
		
		// Use LinkedHashMap to preserve insertion order while deduplicating
		Map<String, ViolationDto> violationMap = new LinkedHashMap<>();
		
		for (ViolationDto violation : violationDetails) {
			// Create composite key: qualifier-stripped purl + type (same as getViolationKey),
			// so bare and qualifier-bearing purls for the same package collapse here too
			String key = Utils.purlIdentity(violation.purl()) + violation.type().name();
			
			if (violationMap.containsKey(key)) {
				// Merge sources if duplicate found
				ViolationDto existing = violationMap.get(key);
				Set<FindingSourceDto> combinedSources = new LinkedHashSet<>();
				if (existing.sources() != null) {
					combinedSources.addAll(existing.sources());
				}
				if (violation.sources() != null) {
					combinedSources.addAll(violation.sources());
				}
				
				// Keep existing violation but with merged sources and earlier attributedAt
				ViolationDto merged = new ViolationDto(
					existing.purl(),
					existing.type(),
					existing.license(),
					existing.violationDetails(),
					combinedSources,
					existing.analysisState(),
					existing.analysisDate(),
					selectEarlierDate(existing.attributedAt(), violation.attributedAt())
				);
				violationMap.put(key, merged);
			} else {
				violationMap.put(key, violation);
			}
		}
		
		violationDetails = new LinkedList<>(violationMap.values());
	}
	
	/**
	 * Deduplicate weaknesses by fingerprint
	 */
	public void deduplicateWeaknesses() {
		if (weaknessDetails == null || weaknessDetails.isEmpty()) {
			return;
		}
		
		// Use LinkedHashMap to preserve insertion order while deduplicating
		Map<String, WeaknessDto> weaknessMap = new LinkedHashMap<>();
		
		for (WeaknessDto weakness : weaknessDetails) {
			// Use fingerprint as key (same as mergeWeaknessDtos)
			String key = weakness.fingerprint();
			
			if (weaknessMap.containsKey(key)) {
				// Merge sources if duplicate found
				WeaknessDto existing = weaknessMap.get(key);
				Set<FindingSourceDto> combinedSources = new LinkedHashSet<>();
				if (existing.sources() != null) {
					combinedSources.addAll(existing.sources());
				}
				if (weakness.sources() != null) {
					combinedSources.addAll(weakness.sources());
				}
				
				// Keep existing weakness but with merged sources and earlier attributedAt
				WeaknessDto merged = new WeaknessDto(
					existing.cweId(),
					existing.ruleId(),
					existing.location(),
					existing.fingerprint(),
					existing.severity(),
					combinedSources,
					existing.analysisState(),
					existing.analysisDate(),
					selectEarlierDate(existing.attributedAt(), weakness.attributedAt())
				);
				weaknessMap.put(key, merged);
			} else {
				weaknessMap.put(key, weakness);
			}
		}
		
		weaknessDetails = new LinkedList<>(weaknessMap.values());
	}

	public List<VulnViolationsChartDto> convertToChartDto (ZonedDateTime createdDate) {
		return convertToChartDto(createdDate, true);
	}

	/**
	 * {@code includeKevSeries=false} is for callers rehydrating from stored
	 * numeric-metrics maps written before the {@code kevCount} key existed:
	 * such a map cannot distinguish "0 KEV findings" from "not measured", so
	 * the point is omitted and the series starts where the data starts.
	 */
	public List<VulnViolationsChartDto> convertToChartDto (ZonedDateTime createdDate, boolean includeKevSeries) {
		List<VulnViolationsChartDto> vulnViolDtos = new LinkedList<>();
		vulnViolDtos.add(new VulnViolationsChartDto(createdDate, this.getCritical(), "Critical Vulnerabilities"));
		vulnViolDtos.add(new VulnViolationsChartDto(createdDate, this.getHigh(), "High Vulnerabilities"));
		vulnViolDtos.add(new VulnViolationsChartDto(createdDate, this.getMedium(), "Medium Vulnerabilities"));
		vulnViolDtos.add(new VulnViolationsChartDto(createdDate, this.getLow(), "Low Vulnerabilities"));
		vulnViolDtos.add(new VulnViolationsChartDto(createdDate, this.getUnassigned(), "Unassigned Vulnerabilities"));
		if (includeKevSeries) {
			// kevCount is stamped by ReleaseMetricsComputeService and kept fresh by
			// the KEV catalog sync (which re-stamps affected releases without a
			// rescan), so as-of-now KEV membership is correct even for historical
			// releases.
			vulnViolDtos.add(new VulnViolationsChartDto(createdDate, this.getKevCount(), "KEV Vulnerabilities"));
		}
		vulnViolDtos.add(new VulnViolationsChartDto(createdDate, this.getPolicyViolationsLicenseTotal(), "License Violations"));
		vulnViolDtos.add(new VulnViolationsChartDto(createdDate, this.getPolicyViolationsOperationalTotal(), "Operational Violations"));
		vulnViolDtos.add(new VulnViolationsChartDto(createdDate, this.getPolicyViolationsSecurityTotal(), "Security Violations"));
		return vulnViolDtos;
	}
}
