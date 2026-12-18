/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/

package io.reliza.common;

import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.commons.lang3.RegExUtils;
import org.apache.commons.lang3.StringUtils;
import org.cyclonedx.generators.BomGeneratorFactory;
import org.cyclonedx.generators.json.BomJsonGenerator;
import org.cyclonedx.model.Bom;
import org.cyclonedx.model.Commit;
import org.cyclonedx.model.Component;
import org.cyclonedx.model.Hash.Algorithm;
import org.cyclonedx.model.Metadata;
import org.cyclonedx.model.OrganizationalContact;
import org.cyclonedx.model.OrganizationalEntity;
import org.cyclonedx.model.Pedigree;
import org.cyclonedx.model.Component.Type;
import org.cyclonedx.model.ExternalReference;
import org.cyclonedx.model.metadata.ToolInformation;
import org.springframework.core.io.Resource;
import org.springframework.security.access.AccessDeniedException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;
import com.github.packageurl.PackageURLBuilder;

import io.reliza.common.CommonVariables.AuthHeaderParse;
import io.reliza.model.dto.ReleaseMetricsDto.SeveritySource;
import io.reliza.model.dto.ReleaseMetricsDto.SeveritySourceDto;
import io.reliza.model.dto.ReleaseMetricsDto.VulnerabilitySeverity;
import io.reliza.common.CommonVariables.TagRecord;
import io.reliza.exceptions.RelizaException;
import io.reliza.model.ApiKey.ApiTypeEnum;
import io.reliza.model.ArtifactData.DigestRecord;
import io.reliza.model.ArtifactData.DigestScope;
import io.reliza.model.ReleaseData.ReleaseUpdateAction;
import io.reliza.model.BranchData;
import io.reliza.model.OrganizationData;
import io.reliza.model.RelizaData;
import io.reliza.model.DigestAlgorithm;
import lombok.extern.slf4j.Slf4j;


@Slf4j
public class Utils {

	/**
	 * A name as a path segment: accents dropped, lower case, every run of anything else than a
	 * letter or digit one hyphen, no hyphen at either end. "Platform API v2" becomes
	 * platform-api-v2. Empty when nothing usable is left.
	 */
	public static String slug(String name) {
		if (null == name) return "";
		String ascii = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD)
				.replaceAll("\\p{M}+", "");
		return ascii.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
				.replaceAll("^-+|-+$", "");
	}
	private Utils() {} // non-initializable class
	
	// Jackson 3: ObjectMapper is immutable — modules are registered at
	// builder time and there's no findAndRegisterModules() runtime hook
	// (auto-detection happens during JsonMapper.builder().build()).
	// WRITE_DATES_AS_TIMESTAMPS moved off SerializationFeature onto the
	// new DateTimeFeature enum, and the default flipped from on → off.
	// We rely on numeric epoch-seconds-with-nanos for ZonedDateTime in
	// JSONB columns (the metrics_revision UPDATE on rearm.releases casts
	// to numeric), so re-enable it explicitly. Same for nanosecond
	// resolution which used to default-on under Jackson 2's
	// JavaTimeModule. WRITE_DURATIONS_AS_TIMESTAMPS keeps the on-disk
	// Duration shape consistent.
	// Jackson 3's default CREATOR visibility is PUBLIC_ONLY, which hides
	// the package-private all-args constructor Lombok's @Builder produces.
	// Loosen to NON_PRIVATE so Jackson can use those ctors with parameter
	// names (Spring Boot 4 keeps `-parameters` on by default) — that's
	// what makes our many @Data @Builder DTOs round-trip without us
	// having to annotate every single one with @NoArgsConstructor.
	// DO NOT bind org.cyclonedx.model.* with this mapper -- use CDX_OM below.
	// See the CDX_OM javadoc for why; both directions are affected.
	public static final ObjectMapper OM = JsonMapper.builder()
			.changeDefaultVisibility(vc -> vc.withCreatorVisibility(
					com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.NON_PRIVATE))
			.enable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
			.enable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATE_TIMESTAMPS_AS_NANOSECONDS)
			.enable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DURATIONS_AS_TIMESTAMPS)
			.build();

	/**
	 * The ONLY mapper that may bind {@code org.cyclonedx.model.*} types.
	 *
	 * <p>cyclonedx-core-java is a <b>Jackson 2</b> library and {@link #OM} is
	 * Jackson 3 ({@code tools.jackson}). Annotations themselves are not the
	 * problem -- {@code com.fasterxml.jackson.annotation.*} was never renamed, so
	 * {@code @JsonProperty("bom-ref")} and friends still apply. What Jackson 3
	 * cannot honour is {@code @JsonSerialize/@JsonDeserialize(using = ...)}
	 * pointing at handlers that extend Jackson 2 databind classes, which 25 of the
	 * library's model types rely on. Both directions break, differently:
	 *
	 * <ul>
	 *   <li>Reading: {@code LicenseChoice} is a single object in Java but an ARRAY
	 *       on the wire, bridged by {@code LicenseDeserializer}. Binding with OM
	 *       threw MismatchedInputException on the first component carrying
	 *       licenses -- loud, and fixed in ReleaseService.buildVdrBom.</li>
	 *   <li>Writing: date fields are bridged by {@code CustomDateSerializer}.
	 *       Binding with OM does NOT throw -- it silently emits epoch millis
	 *       ({@code "published":1750000000000}) where the spec requires
	 *       ISO-8601 ({@code "published":"2025-06-15T15:06:40Z"}), because OM
	 *       enables WRITE_DATES_AS_TIMESTAMPS. Silent, so it survived far longer.</li>
	 * </ul>
	 *
	 * <p>Upgrading the library does not remove the need for this: 13.0.0 is still
	 * Jackson 2, and upstream has no Jackson 3 migration open.
	 *
	 * <p>Configured to match what the library's own {@code BomJsonGenerator}
	 * emits: NON_NULL inclusion, plus {@code LicenseChoiceSerializer} so nested
	 * licenses serialize as the wire array rather than the default bean shape.
	 * ({@link CdxLicenseUtil} keeps its own narrower mapper on purpose -- it
	 * round-trips license arrays through {@code convertValue}, where NON_NULL
	 * would change the stored shape.)
	 */
	public static final com.fasterxml.jackson.databind.ObjectMapper CDX_OM;
	static {
		CDX_OM = new com.fasterxml.jackson.databind.ObjectMapper();
		CDX_OM.setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL);
		com.fasterxml.jackson.databind.module.SimpleModule cdxModule =
				new com.fasterxml.jackson.databind.module.SimpleModule();
		cdxModule.addSerializer(org.cyclonedx.model.LicenseChoice.class,
				new org.cyclonedx.util.serializer.LicenseChoiceSerializer(false, org.cyclonedx.Version.VERSION_16));
		CDX_OM.registerModule(cdxModule);
	}

	/**
	 * The ONLY mapper that may bind a JSONB payload that hypersistence
	 * {@code JsonBinaryType} wrote -- currently {@code SupportData}.
	 *
	 * <p>This IS hypersistence's own mapper, not a copy: reading a stored payload
	 * with any other configuration risks parsing it differently from the way the
	 * entity path would, and a divergence there is silent. {@link #OM} cannot be
	 * used, because it is Jackson 3 ({@code tools.jackson}) and the payloads were
	 * written by Jackson 2.
	 *
	 * <p>Exposed here rather than reached for directly so that the codebase keeps a
	 * single place where named mappers and their constraints are written down.
	 */
	public static final com.fasterxml.jackson.databind.ObjectMapper JSONB_OM =
			io.hypersistence.utils.hibernate.type.util.ObjectMapperWrapper.INSTANCE.getObjectMapper();
	
	public static final ZoneId UTC_ZONE_ID = ZoneId.of("UTC");
	public static final ZoneOffset UTC_ZONE_OFFSET = ZoneOffset.of("Z");
	
	private static final Map<String, Algorithm> hashAlgorithmMap;
	
	private static final String UUID_REGEX =
			  "[a-f0-9]{8}(?:-[a-f0-9]{4}){4}[a-f0-9]{8}";
	
	static {
		Map<String, Algorithm> algoBuilderMap = Map.of("md5", Algorithm.MD5, "sha1", Algorithm.SHA1, "sha256", Algorithm.SHA_256, "sha-256", Algorithm.SHA_256,
				"sha384", Algorithm.SHA_384, "sha-384", Algorithm.SHA_384, "sha512", Algorithm.SHA_512, "sha-512", Algorithm.SHA_512);
		hashAlgorithmMap = Collections.unmodifiableMap(algoBuilderMap);
	}
	
	public static Algorithm resolveHashAlgorithm (String hashString) {
		return hashAlgorithmMap.get(hashString);
	}
	
	
	public static UUID parseUuidFromObject (Object uuidObj) {
		UUID uuid = null;
		if (uuidObj instanceof String) {
			uuid = UUID.fromString((String) uuidObj);
		} else if (uuidObj instanceof UUID) {
			uuid = (UUID) uuidObj;
		} else {
			// TODO: add proper error handling
			throw new IllegalStateException("cannot parse uuid");
		}
		return uuid;
	}
	
	public static Map<UUID, Set<UUID>> mapSetStringToUuid (Map<String, Collection<String>> sourceMap) {
		Map<UUID, Set<UUID>> retMap = new HashMap<>();
		sourceMap.entrySet().forEach(entry -> {
			Set<UUID> targetUuidSet = entry.getValue()
											.stream()
											.map(UUID::fromString)
											.collect(Collectors.toSet());
			retMap.put(UUID.fromString(entry.getKey()), targetUuidSet);
		});
		return retMap;
	}
	
	public static Set<UUID> collectionStringToUuidSet (Collection<String> sourceCollection) {
		return sourceCollection
								.stream()
								.map(UUID::fromString)
								.collect(Collectors.toSet());
	}
	
	public static boolean isStringUuid (String uuidTest) {
		boolean isUuid = false;
		if (StringUtils.isNotEmpty(uuidTest) && uuidTest.matches(UUID_REGEX)) {
			isUuid = true;
		}
		return isUuid;
	}
	
	public static Map<String,Object> dataToRecord (RelizaData rd) {
		@SuppressWarnings("unchecked")
		Map<String,Object> recordData = Utils.OM.convertValue(rd, LinkedHashMap.class);
		return recordData;
	}
	
	/**
	 * The record with the row's stored TEA id in place of whatever the caller's copy carried
	 * (TEA-5 round 4, T-10 point 4): a whole-record save is never a writer of that key, so it
	 * cannot erase a mint that committed after the caller's read, nor introduce an id. A row
	 * without an id leaves the key out. Used by the component, organization and artifact funnels.
	 */
	public static Map<String, Object> withStoredTeaUuid(Map<String, Object> recordData, Optional<String> stored) {
		Map<String, Object> out = new LinkedHashMap<>(recordData);
		if (stored.isPresent()) {
			out.put(CommonVariables.TEA_UUID_FIELD, stored.get());
		} else {
			out.remove(CommonVariables.TEA_UUID_FIELD);
		}
		return out;
	}

	public static LocalDateTime convertZonedDateTimeToLocalUtc (ZonedDateTime zdt) {
		ZonedDateTime zdtUtc = zdt.withZoneSameInstant(UTC_ZONE_ID);
		return zdtUtc.toLocalDateTime();
	}
	
	/**
	 * Note, to work, date time string must be in the iso strict format
	 * i.e. for git log use --date=iso-strict 
	 * https://www.git-scm.com/docs/git-log#Documentation/git-log.txt---dateltformatgt
	 * for bash shell use date -Iseconds
	 * @param dateTimeStr
	 * @return
	 */
	public static LocalDateTime parseTimeZonedDateToLocalDateTimeUtc (String dateTimeStr) {
		dateTimeStr = prepareDateStringForParse(dateTimeStr);
		ZonedDateTime zdt = ZonedDateTime.parse(dateTimeStr);
		return convertZonedDateTimeToLocalUtc(zdt);
	}
	
	public static Long parseTimeZonedDateToEpochSecond (String dateTimeStr) {
		dateTimeStr = prepareDateStringForParse(dateTimeStr);
		ZonedDateTime zdt = ZonedDateTime.parse(dateTimeStr);
		return zdt.toEpochSecond();
	}
	
	public static ZonedDateTime parseTimeZonedStringToDate(String dateTimeStr) {
		dateTimeStr = prepareDateStringForParse(dateTimeStr);
		return ZonedDateTime.parse(dateTimeStr);
	}
	
	public static ZonedDateTime parseGolangDateTime(String dateTimeStr){
		ZonedDateTime parsedTime = null;
		try {
			parsedTime = parseGolangDateTimeOrThrow(dateTimeStr);
		} catch (Exception e) {
			log.warn("Exception when parsing dateTimeStr = " + dateTimeStr, e);
		}
		return parsedTime;
	}

	/**
	 * {@link #parseGolangDateTime(String)} without its log line: the same value, and null where that
	 * method returns null. For text a caller sent that is read on every page load, so it is never
	 * logged (TPF-296).
	 */
	public static ZonedDateTime parseGolangDateTimeQuiet(String dateTimeStr) {
		try {
			return parseGolangDateTimeOrThrow(dateTimeStr);
		} catch (DateTimeException e) {
			// deliberately not logged: the text is the sender's, and the caller reads it on every request
			return null;
		}
	}

	/** The one parsing rule of the two methods above: null for an empty text, throws on unreadable text. */
	private static ZonedDateTime parseGolangDateTimeOrThrow(String dateTimeStr) {
		ZonedDateTime parsedTime = null;
		if (StringUtils.isNotEmpty(dateTimeStr)) {
			// check if we're dealing with legacy format - TODO: remove
			// go time comes as - 2021-04-21 14:50:08.90554933 +0000 UTC m=+0.001529412
			// need to remove m= part
			if (dateTimeStr.contains(" m=")) {
				String noMParamDateTimeStrArr = dateTimeStr.split(" m=")[0];
				DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.n Z z");
				parsedTime = ZonedDateTime.parse(noMParamDateTimeStrArr, formatter);
			} else {
				parsedTime = ZonedDateTime.parse(dateTimeStr);
			}
		}
		return parsedTime;
	}
	/**
	 * Apparently some os'es - particularly DIND in GitLab CI don't send correctly formatted date time,
	 * so we will fix it here
	 * @param dateTimeStr
	 * @return
	 */
	private static String prepareDateStringForParse (String dateTimeStr) {
		// TODO handle non-utc timezones later
		return dateTimeStr.replace("+0000", "+00:00");
	}
	
	/**
	 * We'll be storing epoch time timestamps in data model
	 * @param epochSecond
	 * @return
	 */
	public static LocalDateTime constructDateObjectFromEpochSecond (Long epochSecond) {
		return LocalDateTime.ofEpochSecond(epochSecond, 0, UTC_ZONE_OFFSET);
	}
	
	/**
	 * LocalDateTime must be relative to UTC
	 * @param ldt
	 * @return
	 */
	public static Long convertLocalDateTimeToEpochSecond (LocalDateTime ldt) {
		return ldt.toEpochSecond(UTC_ZONE_OFFSET);
	}

	/**
	 * Epoch seconds with the fraction kept, the form the artifact {@code lastScanned}
	 * stamp and the synthetic fan-out cutoff are compared in. Both sides of that
	 * comparison must convert the same way.
	 */
	public static double toFractionalEpochSecond (ZonedDateTime zdt) {
		return zdt.toEpochSecond() + (zdt.getNano() / 1_000_000_000.0);
	}

	/**
	 * Time from jira comes in the format 2021-08-03T16:10:03.937-04:00
	 * @param dateTimeStr
	 * @return ZonedDateTime
	 */
	public static ZonedDateTime convertISO8601StringToZonedDateTime(String dateTimeStr){
		ZonedDateTime parsedTime = null;
		try {
			if (StringUtils.isNotEmpty(dateTimeStr)) {
				parsedTime = OffsetDateTime.parse(dateTimeStr, DateTimeFormatter.ofPattern( "uuuu-MM-dd'T'HH:mm:ss.SSSX" )).toZonedDateTime();
			}
		} catch (Exception e) {
			log.warn("Exception when parsing dateTimeStr = " + dateTimeStr, e);
		}
		return parsedTime;
	}

	public static boolean uriEquals(String uri1, String uri2) {
		// Canonicalize both sides to the VCS repository storage key form so
		// every spelling of the same repository compares equal. NB: this used
		// to compare uri1 against itself and always returned true, which left
		// the VCS mismatch check in populateSourceCodeEntryByVcsAndCommit dead.
		// Known limitation: provider-specific split forms that differ in path
		// structure (e.g. Azure DevOps 'dev.azure.com/org/proj/_git/repo' vs
		// 'ssh.dev.azure.com/v3/org/proj/repo') are not equated -- callers
		// must not treat a false result as proof of a different repository.
		return StringUtils.equalsIgnoreCase(canonicalVcsUriForComparison(uri1), canonicalVcsUriForComparison(uri2));
	}

	/**
	 * Canonicalize a VCS URI for equality comparison only (not for storage or
	 * lookup keys): strips the ssh scheme on top of what
	 * {@link #normalizeVcsUri} (http/https scheme, user@) and
	 * {@link #cleanVcsUri} (git@, trailing .git, scp-style colon) remove, and
	 * drops a trailing slash.
	 */
	private static String canonicalVcsUriForComparison(String uri) {
		if (uri == null) return null;
		String canonical = RegExUtils.replaceFirst(uri, "^ssh://", "");
		canonical = cleanVcsUri(normalizeVcsUri(canonical));
		return StringUtils.stripEnd(canonical, "/");
	}
	
	/**
	 * Normalize VCS URI by stripping scheme (https://, http://) and username.
	 * E.g., https://relizaio@dev.azure.com/path -> dev.azure.com/path
	 * Used for VCS repository lookups and component creation.
	 */
	public static String normalizeVcsUri(String uri) {
		if (uri == null) return null;
		String normalized = uri;
		// Strip scheme
		if (normalized.startsWith("https://")) {
			normalized = normalized.substring(8);
		} else if (normalized.startsWith("http://")) {
			normalized = normalized.substring(7);
		}
		// Strip username@ prefix if present
		int atIndex = normalized.indexOf('@');
		if (atIndex > 0 && atIndex < normalized.indexOf('/')) {
			normalized = normalized.substring(atIndex + 1);
		}
		return normalized;
	}
	
	public static String cleanString (String dirtyString) {
		String cleanString = dirtyString.trim();
		cleanString = cleanString.replaceFirst("\r\n$", "");
		cleanString = cleanString.replaceFirst("\n$", "");
		cleanString = cleanString.replaceFirst("\r$", "");
		return cleanString;
	}
	
	public static Optional<DigestRecord> convertDigestStringToRecord (String digestString) {
		return convertDigestStringToRecord(digestString, DigestScope.ORIGINAL_FILE);
	}

	public static Optional<DigestRecord> convertDigestStringToRecord (String digestString, DigestScope scope) {
		Optional<DigestRecord> convertedDigest = Optional.empty();
		String cleanedDigest = cleanString(digestString);
		if (StringUtils.isNotEmpty(cleanedDigest)) {
			String[] digestParts = cleanedDigest.split(":", 2);
			if (digestParts.length == 2) {
				String digestTypeString = digestParts[0];
				String digestValue = digestParts[1];
				
				DigestAlgorithm checksumType = parseDigestType(digestTypeString);
				if (null != checksumType) {
					convertedDigest = Optional.of(new DigestRecord(checksumType, digestValue, scope));
				}
			}
		}
		return convertedDigest;
	}
	
	/**
	 * Refuses caller input that declares a digest scope only the server may write.
	 *
	 * <p>{@code DigestScope} is one enum behind both the GraphQL output type
	 * {@code DigestRecord} and the input types {@code DigestRecordInput} /
	 * {@code SoftwareMetadataInput}, so every value added to it becomes settable by a caller.
	 * For ORIGINAL_FILE that is the intent -- it means "someone told us this digest". For the
	 * server-derived scopes it would be a forgery: AS_UPLOADED asserts that WE hashed the
	 * uploaded bytes, and RAW_OCI_STORAGE selects which blob the raw download fetches out of a
	 * repository shared across organizations. Either accepted from input would let a caller
	 * choose the checksum published in their name, or aim a download at bytes that are not
	 * theirs. REARM is rebom's normalized {@code bomDigest}, the content identity the SBOM
	 * pipeline joins on (SAFE-12): a caller who chose it would choose which canonical component
	 * set an artifact joins or keeps.
	 *
	 * <p>Refused rather than silently stripped: a client sending one of these is either
	 * mistaken about what the field means or probing, and dropping it quietly teaches neither
	 * of them anything. Shared by the artifact and deliverable write paths, which are the two
	 * places {@code DigestRecordInput} reaches the server.
	 */
	public static void rejectServerDerivedDigestScopes (Collection<DigestRecord> digestRecords) throws RelizaException {
		if (null == digestRecords || digestRecords.isEmpty()) return;
		Optional<DigestScope> declared = digestRecords.stream()
			.map(DigestRecord::scope)
			.filter(Objects::nonNull)
			.filter(scope -> !scope.isClientDeclarable())
			.findFirst();
		if (declared.isPresent()) {
			throw new RelizaException("Digest scope " + declared.get()
				+ " is computed by ReARM and may not be supplied on upload.");
		}
	}

	/**
	 * Refuses a caller-declared {@link DigestScope#OCI_STORAGE} record on an artifact write
	 * (FDAW-79, 3.2a). On an artifact stored in ReARM that scope is the manifest digest the
	 * download pulls by, out of a registry repository every organization of the instance shares,
	 * so it is the server's to write: {@code uploadArtifact} adds it from the storage service's
	 * answer. Any algorithm and any digest, null included, is refused; other scopes pass.
	 *
	 * <p>Artifacts only. A deliverable's OCI_STORAGE record is a container image digest that
	 * callers do declare, which is why the scope is not in {@code DigestScope.SERVER_DERIVED}.
	 */
	public static void rejectDeclaredStorageDigestScope (Collection<DigestRecord> digestRecords) throws RelizaException {
		if (null == digestRecords || digestRecords.isEmpty()) return;
		boolean declared = digestRecords.stream()
			.filter(Objects::nonNull)
			.anyMatch(dr -> DigestScope.OCI_STORAGE == dr.scope());
		if (declared) {
			throw new RelizaException("Digest scope OCI_STORAGE is computed by ReARM and may not be supplied on an artifact.");
		}
	}

	/**
	 * Lowercase hex sha256 of a resource's bytes, read by streaming (nothing held in memory), in
	 * the form {@link #bytesToHexSha256} answers (FDAW-79). A resource that cannot be read is a
	 * {@link RelizaException} with the text the rebom upload path uses.
	 */
	public static String resourceToHexSha256 (Resource resource) throws RelizaException {
		MessageDigest md;
		try {
			md = MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 unavailable", e);
		}
		try (InputStream in = new DigestInputStream(resource.getInputStream(), md)) {
			byte[] buf = new byte[8192];
			while (in.read(buf) != -1) {
				// the DigestInputStream updates md
			}
		} catch (IOException e) {
			throw new RelizaException("Cannot read uploaded artifact.");
		}
		return HexFormat.of().formatHex(md.digest());
	}

	/**
	 * Lowercase hex sha256 of the supplied bytes, in the form {@link DigestRecord} carries.
	 * Shared by artifact ingest and download-time verification so the two sides of that
	 * comparison cannot drift apart in how they render a hash.
	 */
	public static String bytesToHexSha256 (byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (NoSuchAlgorithmException e) {
			// SHA-256 is required of every JRE.
			throw new IllegalStateException("SHA-256 unavailable", e);
		}
	}

	/**
	 * Lowercase hex SHA-256 of the UTF-8 bytes of {@code value}. Import dedupe hashes and
	 * stored CLI session codes depend on this exact rendering.
	 */
	public static String sha256Hex (String value) {
		return bytesToHexSha256(value.getBytes(StandardCharsets.UTF_8));
	}

	  /**
	   * Parses a digest type string (e.g., "SHA256", "sha256") to the corresponding enum value.
	   * Handles common variations and case-insensitive matching.
	   * 
	   * @param digestTypeString the digest type string to parse
	   * @return the corresponding TeaArtifactChecksumType, or null if not supported
	   */
	  public static DigestAlgorithm parseDigestType(String digestTypeString) {
	    if (digestTypeString == null || digestTypeString.trim().isEmpty()) {
	      return null;
	    }
	    
	    String upperCaseType = digestTypeString.toUpperCase().trim();
	    
	    switch (upperCaseType) {
	      case "MD5":
	        return DigestAlgorithm.MD5;
	      case "SHA1":
	        return DigestAlgorithm.SHA_1;
	      case "SHA256":
	        return DigestAlgorithm.SHA_256;
	      case "SHA384":
	        return DigestAlgorithm.SHA_384;
	      case "SHA512":
	        return DigestAlgorithm.SHA_512;
	      case "SHA3256":
	      case "SHA3_256":
	        return DigestAlgorithm.SHA3_256;
	      case "SHA3384":
	      case "SHA3_384":
	        return DigestAlgorithm.SHA3_384;
	      case "SHA3512":
	      case "SHA3_512":
	        return DigestAlgorithm.SHA3_512;
	      case "BLAKE2B256":
	      case "BLAKE2B_256":
	        return DigestAlgorithm.BLAKE2B_256;
	      case "BLAKE2B384":
	      case "BLAKE2B_384":
	        return DigestAlgorithm.BLAKE2B_384;
	      case "BLAKE2B512":
	      case "BLAKE2B_512":
	        return DigestAlgorithm.BLAKE2B_512;
	      case "BLAKE3":
	        return DigestAlgorithm.BLAKE3;
	      default:
	        return null; // Unsupported digest type
	    }
	  }

	public static String getNullable(String nullable) {
		if (nullable == null || nullable.trim().isEmpty()) {
			return "";
		}
		return nullable;
	}

	public static <T> T first(T[] array) {
		return array[0];
	}
	
	public static <T> T last(T[] array) {
		return array[array.length - 1];
	}

	public static <T> T[] drop(int numberOfItemsToDrop, T[] array) {
		return drop(numberOfItemsToDrop, 0, array);
	}

	public static <T> T[] drop(int fromStart, int fromEnd, T[] array) {
		return Arrays.copyOfRange(array, fromStart, array.length - fromEnd);
	}
	
	public static String stringifyZonedDateTimeForSql (ZonedDateTime zdt) {
		return zdt.toString().split("\\[")[0];
	}

	public static String zonedDateTimeToString(ZonedDateTime dateTime, String zoneIdStr){
		String stringDate = "";
		try {
			if(null != dateTime){
				DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd, hh:mm a z");
				if (StringUtils.isNotEmpty(zoneIdStr)) {
					try {
						ZoneId z = ZoneId.of(zoneIdStr);
						formatter = formatter.withZone(z);
					} catch (Exception e) {
						log.warn("Could not parse zone from id string = " + zoneIdStr);
					}
				}
				stringDate = dateTime.format(formatter);
			}
		} catch (Exception e) {
			log.warn("Exception when formating ZonedDateTime", e);
		}
		return stringDate;
	}
	
	/**
	 * Strip and replace with _ characters that are illegal for docker tag
	 * @param baseVersion
	 * @return
	 */
	public static String dockerTagSafeVersion (String baseVersion) {
		// TODO: if there are new details in https://github.com/moby/moby/issues/16304,
		// https://github.com/opencontainers/distribution-spec/issues/154, this may be reviewed
		return baseVersion.replaceAll("[^[\\w][\\w.-]{0,127}]", "_");
	}

	/**
	 * Strip any trailing {@code :tag} and {@code @digest} from a container
	 * image identifier. Used when emitting CycloneDX container components
	 * so a deliverable whose stored {@code displayIdentifier} happens to
	 * already include {@code :tag} (multiple ingestion paths into ReARM
	 * leave it that way) doesn't end up doubled when the BOM emitter
	 * sets {@code component.version} separately.
	 *
	 * <p>Conservative against hostnames that include a port — colon search
	 * starts after the last forward-slash, so e.g.
	 * {@code registry.example.com:5000/foo:1.0} trims to
	 * {@code registry.example.com:5000/foo} (port preserved). Idempotent —
	 * applying twice produces the same result.
	 *
	 * @param imageName raw container display identifier
	 * @return identifier with trailing tag/digest stripped, or the input
	 *         unchanged if neither is present (or if {@code imageName} is
	 *         null/empty)
	 */
	public static String stripContainerTagAndDigest(String imageName) {
		if (imageName == null || imageName.isEmpty()) return imageName;
		String result = imageName;
		int lastSlash = result.lastIndexOf('/');
		int searchFrom = Math.max(lastSlash, 0);
		int atIdx = result.indexOf('@', searchFrom);
		if (atIdx >= 0) {
			result = result.substring(0, atIdx);
		}
		int colonIdx = result.indexOf(':', searchFrom);
		if (colonIdx >= 0) {
			result = result.substring(0, colonIdx);
		}
		return result;
	}
	
	public static String cleanBranch(String branch) {
		// Handle GitHub PR refs FIRST (before generic remote stripping):
		// refs/remotes/pull/123/merge -> pull/123/merge (remote tracking of PR)
		// refs/pull/123/merge -> pull/123/merge (direct PR ref)
		branch = branch.replaceAll("refs/remotes/pull/", "pull/");
		branch = branch.replaceAll("refs/pull/", "pull/");

		branch = branch.replaceAll("refs/tags/", "tags/");
		branch = branch.replaceAll("refs/remotes/tags/", "tags/");
		// Handle Azure DevOps PR refs:
		// refs/remotes/pullrequest/123/merge -> pullrequest/123/merge
		// refs/pullrequest/123/merge -> pullrequest/123/merge
		branch = branch.replaceAll("refs/remotes/pullrequest/", "pullrequest/");
		branch = branch.replaceAll("refs/pullrequest/", "pullrequest/");
		// Handle regular remote tracking branches: refs/remotes/{remote}/ -> empty
		// Use ^refs/remotes/ to ensure we only match at the beginning and don't strip already-cleaned prefixes like tags/
		branch = branch.replaceAll("^refs/remotes/[^/]+/", "");
		branch = branch.replaceAll("refs/heads/", ""); // GitHub sends like this
		branch = branch.replaceFirst("^origin/", ""); // Jenkins may send like this
		return branch;
	}
	
	/**
	 * Tracker shorthands a board source may be written in, mapped to the git host they mean.
	 *
	 * <p>This table exists to ACCEPT existing boards, not to restrict new ones. A board source is a
	 * tracker reference -- where issues and pull requests live -- and is conventionally written
	 * {@code github:owner/repo}. A git repository is a different thing: it has a URI, on any host,
	 * and a documents repository on self-hosted Gitea or GitLab has no tracker shorthand at all.
	 * So a documents repo is always a plain git URI, and this table is consulted only when
	 * checking whether such a URI corresponds to one of the board's sources.
	 *
	 * <p>Nothing here restricts the hosts ReARM works with. An unknown prefix is simply not a
	 * shorthand, and the string is canonicalised as the URI it appears to be.
	 */
	/**
	 * Hosted defaults live in {@link io.reliza.model.tracker.TrackerProvider}, which is the one
	 * table: a second copy here is how a provider added in one place goes missing in the other.
	 * This expansion keeps its own behaviour for every non-board caller of
	 * {@link #canonicalVcsUri} -- general VCS canonicalisation does not route through the tracker
	 * parser, which enforces a grammar this path must not.
	 */
	private static String trackerShorthandHost(String prefix) {
		return io.reliza.model.tracker.TrackerProvider.byName(prefix)
				.map(io.reliza.model.tracker.TrackerProvider::defaultHost)
				.orElse(null);
	}

	/**
	 * The comparable form of a VCS URI: scheme, credentials and {@code .git} removed, the
	 * {@code git@host:path} colon turned into a slash, and a tracker shorthand expanded to its host.
	 *
	 * <p>Every form of one repository has to reduce to one string, or two references to the same
	 * repository compare unequal and the caller quietly does the wrong thing. That is not
	 * hypothetical: comparing a board's {@code github:acme/docs} against a stored
	 * {@code github.com/acme/docs} silently never matched, so the sign-off lock check found no
	 * components and never fired.
	 *
	 * <pre>
	 *   https://github.com/acme/docs      -> github.com/acme/docs
	 *   git@github.com:acme/docs.git      -> github.com/acme/docs
	 *   github:acme/docs                  -> github.com/acme/docs   (tracker shorthand)
	 *   https://git.example.com/team/docs -> git.example.com/team/docs
	 *   git@git.example.com:team/docs.git -> git.example.com/team/docs
	 * </pre>
	 */
	public static String canonicalVcsUri (String uri) {
		if (StringUtils.isBlank(uri)) return uri;
		return cleanVcsUri(normalizeVcsUri(stripGitSchemes(expandTrackerShorthand(uri.trim()))));
	}

	/**
	 * Strip {@code ssh://} and {@code git://}, which {@link #normalizeVcsUri} does not.
	 *
	 * <p>Handled here rather than there because normalizeVcsUri is shared with paths that have
	 * their own expectations about what they are given; this function owns the comparable form.
	 * Without it an {@code ssh://} remote -- the common shape on self-hosted git -- canonicalised
	 * to {@code ssh///git@host/path} and matched nothing, so a board configured with one failed
	 * both the sources check and the publish equality check.
	 */
	private static String stripGitSchemes (String uri) {
		String s = uri;
		for (String scheme : new String[] {"ssh://", "git://", "git+ssh://"}) {
			if (StringUtils.startsWithIgnoreCase(s, scheme)) {
				s = s.substring(scheme.length());
				break;
			}
		}
		return s;
	}

	/**
	 * Expand {@code <tracker>:owner/repo} to {@code <host>/owner/repo}, or return the input.
	 *
	 * <p>Only fires when the part before the colon is a KNOWN tracker prefix and contains no dot.
	 * The dot test is what keeps {@code git@github.com:acme/docs} out of here -- that colon is the
	 * scp-style separator and belongs to cleanVcsUri, not to shorthand expansion.
	 */
	private static String expandTrackerShorthand (String uri) {
		int colon = uri.indexOf(':');
		if (colon <= 0) return uri;
		String prefix = uri.substring(0, colon);
		if (prefix.indexOf('.') >= 0 || prefix.indexOf('/') >= 0) return uri;
		String host = trackerShorthandHost(prefix);
		if (null == host) return uri;
		String path = uri.substring(colon + 1);
		return host + "/" + StringUtils.removeStart(path, "/");
	}

	public static String cleanVcsUri (String vcsUri) {				
		vcsUri = RegExUtils.replaceFirst(vcsUri, "^git@", "");
		vcsUri = RegExUtils.replaceFirst(vcsUri, "\\.git$", "");
		vcsUri = RegExUtils.replaceFirst(vcsUri, "http(s)?://", "");
		vcsUri = RegExUtils.replaceFirst(vcsUri, ":", "/"); // only slashs, no colons
		return vcsUri;
	}
	
	/**
	 * Derive VCS repository name from URI.
	 * Handles various Git hosting providers (GitHub, GitLab, Bitbucket, Azure DevOps).
	 * E.g., https://github.com/owner/repo -> owner/repo
	 *       git@github.com:owner/repo.git -> owner/repo
	 *       https://dev.azure.com/org/project/_git/repo -> org/project/_git/repo
	 */
	public static String deriveVcsNameFromUri(String uri) {
		if (uri == null) return null;
		
		String input = uri.trim();
		
		// Strip .git ending
		input = RegExUtils.replaceFirst(input, "\\.git$", "");
		
		// Normalize SSH-like URLs (e.g., git@github.com:owner/repo) to https for parsing
		java.util.regex.Pattern sshPattern = java.util.regex.Pattern.compile("^(?:git@|ssh://git@)([^:]+):(.+)$");
		java.util.regex.Matcher sshMatcher = sshPattern.matcher(input);
		if (sshMatcher.matches()) {
			String host = sshMatcher.group(1);
			String path = sshMatcher.group(2);
			input = "https://" + host + "/" + path;
		}
		
		// Ensure a scheme for URL parsing
		if (!input.toLowerCase().startsWith("http://") && !input.toLowerCase().startsWith("https://")) {
			input = "https://" + input;
		}
		
		// Strip username from URI if present
		input = input.replaceFirst("(https?://)([^@/]+)@", "$1");
		
		try {
			java.net.URI parsedUri = java.net.URI.create(input);
			String hostname = parsedUri.getHost();
			String path = parsedUri.getPath();
			
			// Clean provider-specific path suffixes
			if (hostname.equals("bitbucket.org")) {
				int idx = path.indexOf("/src/");
				if (idx != -1) path = path.substring(0, idx);
			} else if (hostname.equals("github.com")) {
				int idx = path.indexOf("/tree/");
				if (idx != -1) path = path.substring(0, idx);
			} else if (hostname.equals("gitlab.com")) {
				int idx = path.indexOf("/-/");
				if (idx != -1) path = path.substring(0, idx);
			} else if (hostname.equals("dev.azure.com") || hostname.endsWith(".visualstudio.com")) {
				// Azure DevOps: clean paths after _git/repo (e.g., /pullrequest/123)
				int gitIdx = path.indexOf("/_git/");
				if (gitIdx != -1) {
					int afterGit = gitIdx + 6; // length of "/_git/"
					int nextSlash = path.indexOf("/", afterGit);
					if (nextSlash != -1) {
						path = path.substring(0, nextSlash);
					}
				}
			}
			
			// Remove leading slash to get the name
			if (path.startsWith("/")) {
				path = path.substring(1);
			}
			
			// URL-encode spaces to match UI behavior
			path = path.replace(" ", "%20");
			
			return path;
		} catch (IllegalArgumentException e) {
			// If URL parsing fails, return the cleaned input without scheme
			return normalizeVcsUri(uri);
		}
	}
	

	/**
	 * A web link to {@code commit} in the repository at {@code uri}, never carrying the URI's
	 * credentials -- or null when no safe link can be made; callers then show the bare commit
	 * hash (Slack falls back to plain text, Sentinel leaves CommitUri out).
	 *
	 * <p>The rule, on the part after a valid scheme (the whole string if there is none): the
	 * authority ends at the first '/', '?', '#', '\' or whitespace -- where a browser ends it
	 * (WHATWG, RFC 3986). If an '@' comes after that, the URI is ambiguous and there is no link;
	 * otherwise everything up to the last '@' -- which is then inside the authority -- is
	 * credentials and goes. There is no safe way to split the ambiguous shapes. URIs are stored
	 * through {@link #cleanVcsUri}, which turns {@code https://user:token@host/path} into
	 * {@code user/token@host/path}, so a '/' can sit inside the credentials; a password can hold
	 * '/', '@' or "://" of its own; and without credentials an '@' may simply be in the path or
	 * the query. {@code jane@corp.com/glpat-SECRET@git.corp/team/repo} cut at any '@' but the
	 * right one leaks the token, and {@code https://git.corp/grp/x@evil.example} or
	 * {@code https://git.corp?x@evil.example} cut at their '@' point the link at another host. A
	 * missing link costs a click; a wrong one leaks a credential or phishes the reader.
	 *
	 * <p>github.com, gitlab.com and bitbucket.org get their own commit-page shapes only when the
	 * host is exactly one of them (or its www. form) and a repository path follows; anything else
	 * -- {@code evilgithub.com}, a mirror path containing {@code github.com/} -- is linked as a
	 * self-hosted repository.
	 */
	public static String linkifyCommit(String uri, String commit){
		if (null == uri) return null;
		String protocol = "https";
		String rest = uri;
		// Plain index arithmetic, not replaceFirst: the stored URI is user input, and as a regex it
		// both misfired (git+ssh:// never matched itself, so the scheme was doubled) and could
		// backtrack without bound.
		int schemeEnd = uri.indexOf("://");
		if (schemeEnd > 0 && isUriScheme(uri.substring(0, schemeEnd))) {
			protocol = uri.substring(0, schemeEnd);
			rest = uri.substring(schemeEnd + 3);
		}
		if (rest.indexOf('@', authorityEnd(rest)) >= 0) return null;
		rest = rest.substring(rest.lastIndexOf('@') + 1);
		int hostEnd = authorityEnd(rest);
		if (hostEnd < rest.length() && rest.charAt(hostEnd) == '/') {
			String host = StringUtils.removeStart(rest.substring(0, hostEnd).toLowerCase(), "www.");
			String repoPart = rest.substring(hostEnd + 1).toLowerCase();
			String hostedPage = switch (host) {
				case "bitbucket.org" -> "https://bitbucket.org/" + repoPart + "/commits/";
				case "github.com" -> "https://github.com/" + repoPart + "/commit/";
				case "gitlab.com" -> "https://gitlab.com/" + repoPart + "/-/commit/";
				default -> null;
			};
			if (null != hostedPage) return repoPart.isEmpty() ? null : hostedPage + commit;
		}
		String linkifiedCommit = commit;
        if (StringUtils.isNotEmpty(uri)) {
        	if (!rest.endsWith("/")) rest += "/";
        	if (rest.toLowerCase().contains("azure.com")) {
        		linkifiedCommit = protocol + "://" + rest + "commit/" + commit;
        	} else {
        		linkifiedCommit = protocol + "://" + rest + commit;
        	}
        }
        return linkifiedCommit;
	}

	/**
	 * Where the authority of {@code s} (a URI without its scheme) ends: at the first '/', '?',
	 * '#', '\' or whitespace, or at the end.
	 */
	private static int authorityEnd(String s) {
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == '/' || c == '?' || c == '#' || c == '\\' || Character.isWhitespace(c)) return i;
		}
		return s.length();
	}
	
	/** An RFC 3986 scheme: a letter, then letters, digits, '+', '-' or '.'. */
	private static boolean isUriScheme(String s) {
		if (s.isEmpty() || !isAsciiLetter(s.charAt(0))) return false;
		for (int i = 1; i < s.length(); i++) {
			char c = s.charAt(i);
			if (!isAsciiLetter(c) && !(c >= '0' && c <= '9') && c != '+' && c != '-' && c != '.') return false;
		}
		return true;
	}

	private static boolean isAsciiLetter(char c) {
		return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
	}
	
	public static void augmentRootBomComponent (String orgName, org.cyclonedx.model.Component bomComponent) {
		OrganizationalEntity oe = new OrganizationalEntity();
		oe.setName(orgName);
		bomComponent.setSupplier(oe);
	}
	
	/**
	 * The group every ReARM entry under {@code metadata.tools} carries, whichever component
	 * wrote it. Exports keep the entry with every metadata flag: ReARM generated the served
	 * document, so it is one of the tools a reader is owed.
	 */
	public static final String REARM_TOOL_GROUP = "io.reliza";

	/** The name {@link #setRearmBomMetadata} writes, on the documents THIS service generates. */
	public static final String REARM_TOOL_NAME = "ReARM";


	/** The name of the second tool entry: this backend binary, with the version it was built as. */
	public static final String REARM_BACKEND_TOOL_NAME = "rearm-backend";

	/** Where spring-boot-maven-plugin's build-info goal writes build.version (backend/pom.xml). */
	static final String BUILD_INFO_RESOURCE = "META-INF/build-info.properties";

	/**
	 * Values build.version carries when no real version reached the build: the pom literal the
	 * Dockerfile's sed replaces (a local mvn package, an IDE or mvn test build) and the Dockerfile's
	 * ARG VERSION default (an image built without VERSION). Neither is a version anybody shipped.
	 */
	static final Set<String> PLACEHOLDER_BUILD_VERSIONS = Set.of("Version_Managed_By_CI_AND_Reliza", "not_versioned");

	/**
	 * The ReARM product version this server belongs to: REARM_PRODUCT_VERSION, which the chart sets
	 * to its appVersion -- the value the UI shows as the ReARM version, and the one rebom writes on
	 * its tool entry. Null when the deployment does not pass it: a document then names no product
	 * version rather than one nobody built.
	 */
	public static String rearmProductVersion() {
		return rearmProductVersion(System.getenv("REARM_PRODUCT_VERSION"));
	}

	static String rearmProductVersion(String fromEnvironment) {
		return (null == fromEnvironment || fromEnvironment.isBlank()) ? null : fromEnvironment.trim();
	}

	/** Read once: the classpath does not change while the server runs. */
	private static final class RearmBuildVersion {
		private static final String VALUE = buildVersionOn(Utils.class.getClassLoader());
	}

	/**
	 * The version this backend binary was built as (build.version of META-INF/build-info.properties),
	 * or null when the build knew none: no file (IDE, unit tests), blank, or a placeholder of
	 * {@link #PLACEHOLDER_BUILD_VERSIONS}.
	 */
	public static String rearmBuildVersion() {
		return RearmBuildVersion.VALUE;
	}

	/** {@link #rearmBuildVersion()} as read through the given class loader. */
	static String buildVersionOn(ClassLoader classLoader) {
		try (InputStream in = null == classLoader ? null : classLoader.getResourceAsStream(BUILD_INFO_RESOURCE)) {
			if (null == in) return null;
			Properties props = new Properties();
			props.load(in);
			return realBuildVersion(props.getProperty("build.version"));
		} catch (IOException e) {
			log.warn("Could not read {}; the rearm-backend tool entry names no version", BUILD_INFO_RESOURCE, e);
			return null;
		}
	}

	/** The trimmed value when it is a real version; null for absent, blank or a placeholder. */
	static String realBuildVersion(String raw) {
		if (null == raw || raw.isBlank()) return null;
		String v = raw.trim();
		return PLACEHOLDER_BUILD_VERSIONS.contains(v) ? null : v;
	}

	/**
	 * RFC-3339 UTC instant with a trailing Z, the form every timestamp in a generated document takes
	 * (ai-agents/coding_principles.md); never {@code ZonedDateTime.toString()} with its [zone] suffix.
	 * Null in, null out.
	 */
	public static String toRfc3339Utc(ZonedDateTime zdt) {
		return null == zdt ? null : DateTimeFormatter.ISO_INSTANT.format(zdt);
	}

	/**
	 * Writes the document's metadata with two tool entries: ReARM (the product version the deployment
	 * passes) and rearm-backend (the version this binary was built as). Either version is left out
	 * when it is not known; no constant ever stands in for it.
	 */
	public static void setRearmBomMetadata (Bom bom, Component bomComponent) {
		setRearmBomMetadata(bom, bomComponent, rearmProductVersion(), rearmBuildVersion());
	}

	static void setRearmBomMetadata (Bom bom, Component bomComponent,
			String productVersion, String buildVersion) {
		Metadata bomMeta = new Metadata();
		ToolInformation rearmTool = new ToolInformation();
		Component rearmComponent = rearmToolComponent(REARM_TOOL_NAME,
				"Release Governance Platform", productVersion);
		Component backendComponent = rearmToolComponent(REARM_BACKEND_TOOL_NAME,
				"ReARM backend (this server)", buildVersion);
		rearmTool.setComponents(List.of(rearmComponent, backendComponent));
		ZonedDateTime zdt = ZonedDateTime.now();
		bomMeta.setTimestamp(Date.from(zdt.toInstant()));
		if (null != bomComponent) bomMeta.setComponent(bomComponent);
		bomMeta.setToolChoice(rearmTool);
		bom.setMetadata(bomMeta);
	}

	private static Component rearmToolComponent(String name, String description, String version) {
		Component rearmComponent = new Component();
		rearmComponent.setName(name);
		rearmComponent.setType(Type.APPLICATION);
		rearmComponent.setGroup(REARM_TOOL_GROUP);
		OrganizationalEntity oe = new OrganizationalEntity();
		oe.setName("Reliza Incorporated");
		oe.setUrls(List.of("https://reliza.io", "https://rearmhq.com"));
		OrganizationalContact oc = new OrganizationalContact();
		oc.setName("Reliza Incorporated");
		oc.setEmail("info@reliza.io");
		oe.setContacts(List.of(oc));
		rearmComponent.setSupplier(oe);
		rearmComponent.setAuthors(List.of(oc));
		rearmComponent.setDescription(description);
		ExternalReference erRelizaVcs = new ExternalReference();
		erRelizaVcs.setType(org.cyclonedx.model.ExternalReference.Type.VCS);
		erRelizaVcs.setUrl("ssh://git@github.com/relizaio/rearm.git");
		ExternalReference erRelizaUrl = new ExternalReference();
		erRelizaUrl.setType(org.cyclonedx.model.ExternalReference.Type.WEBSITE);
		erRelizaUrl.setUrl("https://rearmhq.com");
		ExternalReference erRelizaDocs = new ExternalReference();
		erRelizaDocs.setType(org.cyclonedx.model.ExternalReference.Type.DOCUMENTATION);
		erRelizaDocs.setUrl("https://docs.rearmhq.com");
		rearmComponent.setExternalReferences(List.of(erRelizaUrl, erRelizaVcs, erRelizaDocs));
		if (null != version) rearmComponent.setVersion(version);
		return rearmComponent;
	}
	
    public static String resolveTagByKey(String key, List<TagRecord> tags) {
    	String resolvedValue = null;
    	var foundTag = tags.stream().filter(t -> key.equals(t.key())).findFirst();
    	if (foundTag.isPresent()) resolvedValue = foundTag.get().value();
    	return resolvedValue;
    }
    
    // rearm-cd recognises its own chart in the export by the name it derives from this group (rearm-cd---rearm-cd)
    // together with the last part of REARM_CD_HELM_NAME (rearm-cd): change neither before a released rearm-cd
    // knows the new text (TPF-348 3.5.6).
    public static final String REARM_CD_GROUP = "rearm-cd---ReARM CD";

    private static final String REARM_CD_PRODUCT_NAME = "ReARM CD";
    private static final String REARM_CD_PRODUCT_VERSION = "26.12.6";

    // See REARM_CD_GROUP: rearm-cd matches the last part of this address to recognise its own chart.
    public static final String REARM_CD_HELM_NAME = "registry.relizahub.com/library/rearm-cd";
    public static final String REARM_CD_HELM_DIGEST = "4c0de877052755b9e83295d0bccc82df949e60d94919729cdfc0c46aaff61e0b";
    private static final String REARM_CD_HELM_VERSION = "0.6.2";
    private static final String REARM_CD_HELM_COMMIT = "e4b3b86f5a0bb41d6b5d6d2d59918b9602f180cc";
    private static final String REARM_CD_HELM_COMMIT_MESSAGE = "chore: bump helm chart version to 0.6.2 [skip ci]";

    public static final String REARM_CD_CONTAINER_DIGEST = "8e8d7804023542d130740e276c10ee1858f95e0e40b06333585c6b65a38ea06f";
    public static final String REARM_CD_CONTAINER_VERSION = "26.12.2";
    public static final String REARM_CD_CONTAINER_COMMIT = "6e6c89e088ba78e1c4f071c46b1457716cf41c6f";
    public static final String REARM_CD_CONTAINER_COMMIT_MESSAGE = "chore(rearm-cd): CVE sweep, Go 1.26.12, modules, kubectl v1.36.8 (#49)";

    // ReARM Watcher container — sibling to rearm-cd-app under the same ReARM CD product.
    // Was missing from the hard-coded fallback prior to the 26.05.5 BOM update.
    public static final String REARM_WATCHER_CONTAINER_NAME = "registry.relizahub.com/library/rearm-watcher-app";
    public static final String REARM_WATCHER_CONTAINER_DIGEST = "b12e754621d93176fcff1755f7aa39a0cc2ac78ffa61a2e330785adf642bb34b";
    public static final String REARM_WATCHER_CONTAINER_VERSION = "26.11.3";
    public static final String REARM_WATCHER_CONTAINER_COMMIT = "eec3528f925b03f8e387698e9ec54b3ee4a6d88a";
    public static final String REARM_WATCHER_CONTAINER_COMMIT_MESSAGE = "chore(rearm-watcher): CVE sweep, kubectl v1.36.8, ReARM CLI 26.12.4 (#48)";

    public static boolean isRearmCdDigest(String digest) {
    	return ("sha256:" + REARM_CD_HELM_DIGEST).equals(digest) || REARM_CD_HELM_DIGEST.equals(digest);
    }

    public static List<org.cyclonedx.model.Component> getHardCodedRearmCdComponents() {
		// Hard-coded ReARM CD product component
		org.cyclonedx.model.Component rearmCdProduct = new org.cyclonedx.model.Component();
		rearmCdProduct.setGroup(REARM_CD_GROUP);
		rearmCdProduct.setName(REARM_CD_PRODUCT_NAME);
		rearmCdProduct.setVersion(REARM_CD_PRODUCT_VERSION);
		rearmCdProduct.setType(org.cyclonedx.model.Component.Type.APPLICATION);
		org.cyclonedx.model.Property configProp = new org.cyclonedx.model.Property();
		configProp.setName("CONFIGURATION");
		configProp.setValue("default");
		rearmCdProduct.setProperties(List.of(configProp));

		// Hard-coded Reliza CD Helm chart component
		org.cyclonedx.model.Component rearmCdHelm = new org.cyclonedx.model.Component();
		rearmCdHelm.setGroup(REARM_CD_GROUP);
		rearmCdHelm.setName(REARM_CD_HELM_NAME);
		rearmCdHelm.setVersion(REARM_CD_HELM_VERSION);
		rearmCdHelm.setType(org.cyclonedx.model.Component.Type.FILE);
		rearmCdHelm.setMimeType("application/vnd.cncf.helm.config.v1+json");
		rearmCdHelm.setHashes(List.of(new org.cyclonedx.model.Hash(org.cyclonedx.model.Hash.Algorithm.SHA_256, REARM_CD_HELM_DIGEST)));
		Pedigree helmPedigree = new Pedigree();
		Commit helmCommit = new Commit();
		helmCommit.setUid(REARM_CD_HELM_COMMIT);
		helmCommit.setUrl("github.com/relizaio/rearm-cd");
		helmCommit.setMessage(REARM_CD_HELM_COMMIT_MESSAGE);
		helmPedigree.setCommits(List.of(helmCommit));
		rearmCdHelm.setPedigree(helmPedigree);

		// Hard-coded ReARM CD container component
		org.cyclonedx.model.Component rearmCdContainer = new org.cyclonedx.model.Component();
		rearmCdContainer.setGroup(REARM_CD_GROUP);
		rearmCdContainer.setName("registry.relizahub.com/library/rearm-cd-app");
		rearmCdContainer.setVersion(REARM_CD_CONTAINER_VERSION);
		rearmCdContainer.setType(org.cyclonedx.model.Component.Type.CONTAINER);
		rearmCdContainer.setHashes(List.of(new org.cyclonedx.model.Hash(org.cyclonedx.model.Hash.Algorithm.SHA_256, REARM_CD_CONTAINER_DIGEST)));
		Pedigree containerPedigree = new Pedigree();
		Commit containerCommit = new Commit();
		containerCommit.setUid(REARM_CD_CONTAINER_COMMIT);
		containerCommit.setUrl("github.com/relizaio/rearm-cd");
		containerCommit.setMessage(REARM_CD_CONTAINER_COMMIT_MESSAGE);
		containerPedigree.setCommits(List.of(containerCommit));
		rearmCdContainer.setPedigree(containerPedigree);
		org.cyclonedx.model.Property containerSafeVersionProp = new org.cyclonedx.model.Property();
		containerSafeVersionProp.setName("reliza:containerSafeVersion");
		containerSafeVersionProp.setValue(REARM_CD_CONTAINER_VERSION);
		rearmCdContainer.setProperties(List.of(containerSafeVersionProp));

		// Hard-coded ReARM Watcher container component (sibling of rearm-cd-app under the same product).
		org.cyclonedx.model.Component rearmWatcherContainer = new org.cyclonedx.model.Component();
		rearmWatcherContainer.setGroup(REARM_CD_GROUP);
		rearmWatcherContainer.setName(REARM_WATCHER_CONTAINER_NAME);
		rearmWatcherContainer.setVersion(REARM_WATCHER_CONTAINER_VERSION);
		rearmWatcherContainer.setType(org.cyclonedx.model.Component.Type.CONTAINER);
		rearmWatcherContainer.setHashes(List.of(new org.cyclonedx.model.Hash(org.cyclonedx.model.Hash.Algorithm.SHA_256, REARM_WATCHER_CONTAINER_DIGEST)));
		Pedigree watcherPedigree = new Pedigree();
		Commit watcherCommit = new Commit();
		watcherCommit.setUid(REARM_WATCHER_CONTAINER_COMMIT);
		watcherCommit.setUrl("github.com/relizaio/rearm-cd");
		watcherCommit.setMessage(REARM_WATCHER_CONTAINER_COMMIT_MESSAGE);
		watcherPedigree.setCommits(List.of(watcherCommit));
		rearmWatcherContainer.setPedigree(watcherPedigree);
		org.cyclonedx.model.Property watcherSafeVersionProp = new org.cyclonedx.model.Property();
		watcherSafeVersionProp.setName("reliza:containerSafeVersion");
		watcherSafeVersionProp.setValue(REARM_WATCHER_CONTAINER_VERSION);
		rearmWatcherContainer.setProperties(List.of(watcherSafeVersionProp));

		return List.of(rearmCdProduct, rearmCdHelm, rearmCdContainer, rearmWatcherContainer);
    }

    public static String getHardCodedRearmCdBomJson() {
		Bom bom = new Bom();
		for (org.cyclonedx.model.Component c : getHardCodedRearmCdComponents()) {
			bom.addComponent(c);
		}
		setRearmBomMetadata(bom, null);
		BomJsonGenerator generator = BomGeneratorFactory.createJson(org.cyclonedx.Version.VERSION_16, bom);
		try {
			return generator.toJsonNode().toString();
		} catch (Exception e) {
			log.error("error when generating hard-coded reliza-cd bom", e);
			return "{}";
		}
    }

    public static JsonNode readJsonFromResource(Resource resource) throws IOException {
        // Ensure the resource is readable
        if (!resource.exists() || !resource.isReadable()) {
            throw new IOException("Resource is not readable");
        }

        try (InputStream inputStream = resource.getInputStream()) {
            return OM.readTree(inputStream);
        }
    }

	/** The uuid a client-supplied string names; empty when it is blank or not a uuid. */
	public static Optional<UUID> parseUuid (final String uuidStr) {
		Optional<UUID> ou = Optional.empty();
		if (StringUtils.isNotBlank(uuidStr)) {
			try {
				ou = Optional.of(UUID.fromString(uuidStr.trim()));
			} catch (IllegalArgumentException e) {
				// not a uuid: the caller answers it like a uuid that names nothing
			}
		}
		return ou;
	}

	public static UUID resolveProgrammaticComponentId (final String suppliedComponentIdStr, final AuthHeaderParse ahp) {
		UUID suppliedComponentId = null;
		if (StringUtils.isNotEmpty(suppliedComponentIdStr)) {
			suppliedComponentId = UUID.fromString(suppliedComponentIdStr);
		}
		return bindProgrammaticComponentId(suppliedComponentId, ahp);
	}

	/**
	 * The one component-key binding rule for programmatic calls: a component key writes its own
	 * component (naming another is refused); an org-wide or RBAC key writes the one it names, null
	 * when it names none; other key types bind no component.
	 */
	public static UUID bindProgrammaticComponentId (final UUID suppliedComponentId, final AuthHeaderParse ahp) {
		UUID componentId = null;
		if (ApiTypeEnum.COMPONENT == ahp.getType()) {
			componentId = ahp.getObjUuid();
			if (null != suppliedComponentId && !componentId.equals(suppliedComponentId)) {
				throw new AccessDeniedException("Component mismatch.");
			}
		} else if (ApiTypeEnum.ORGANIZATION == ahp.getType()
				|| ApiTypeEnum.ORGANIZATION_RW == ahp.getType()
				|| ahp.isRbacKey()) {
			componentId = suppliedComponentId;
		}
		return componentId;
	}

	public static void addReleaseProgrammaticValidateDeliverables (final List<Map<String,Object>> deliverableList, final BranchData bd) {
		if (null != deliverableList && !deliverableList.isEmpty()) {
			for (var d : deliverableList) {
				String dBranch = (String) d.get("branch");
				if (StringUtils.isEmpty(dBranch)) {
					d.put("branch", bd.getUuid().toString());
				} else if (!UUID.fromString(dBranch).equals(bd.getUuid())) {
					throw new RuntimeException("Branch mismatch");
				}
			}
		}
	}
	
	public record UuidDiff (UUID object, ReleaseUpdateAction diffAction) {}
	
	/**
	 * REMOVED entries in the original list's order, then ADDED entries in the updated list's order
	 * (linked sets), so the diff is deterministic and ADDED follows the order the caller sent.
	 */
	public static List<UuidDiff> diffUuidLists (Collection<UUID> originalList, Collection<UUID> updatedList) {
		List<UuidDiff> diffResults = new LinkedList<>();
		if (null != updatedList) {
			Set<UUID> originalSet = new LinkedHashSet<>();
			if (null != originalList && !originalList.isEmpty()) originalSet.addAll(originalList);
			Set<UUID> updatedSet = new LinkedHashSet<>(updatedList);
			
			originalSet.forEach(o -> {
				if (!updatedSet.contains(o)) diffResults.add(new UuidDiff(o, ReleaseUpdateAction.REMOVED));
			});
			updatedSet.forEach(u -> {
				if (!originalSet.contains(u)) diffResults.add(new UuidDiff(u, ReleaseUpdateAction.ADDED));
			});
		}
		return diffResults;
	}

	/**
	 * Refuses a list of uuids that carries one twice: "{what} uuid {uuid} appears more than once
	 * on this {where}", naming the first repeat. Nulls are not counted; callers mint them first.
	 * The rule engine resolves an action or a rule by its uuid, so a repeated uuid would make it
	 * pick one entry by list order (task TEA-7, round 3, T-5).
	 */
	public static void requireDistinctUuids (Collection<UUID> ids, String what, String where) throws RelizaException {
		if (null == ids) return;
		Set<UUID> seen = new HashSet<>();
		for (UUID id : ids) {
			if (null != id && !seen.add(id)) {
				throw new RelizaException(what + " uuid " + id + " appears more than once on this " + where);
			}
		}
	}

	public static PackageURL setVersionOnPurl (PackageURL origPurl, String version) throws RelizaException {
		try {
			var purlBuilder = PackageURLBuilder.aPackageURL()
				.withType(origPurl.getType())
				.withName(origPurl.getName())
				.withVersion(version);
			
			if (StringUtils.isNotEmpty(origPurl.getNamespace())) purlBuilder.withNamespace(origPurl.getNamespace());
			if (null != origPurl.getQualifiers() && !origPurl.getQualifiers().isEmpty()) {
				origPurl.getQualifiers().entrySet().forEach(q -> {
					purlBuilder.withQualifier(q.getKey(), q.getValue());
				});
			}
			if (StringUtils.isNotEmpty(origPurl.getSubpath())) purlBuilder.withSubpath(origPurl.getSubpath());
			return purlBuilder.build();
		} catch (MalformedPackageURLException e) {
			throw new RelizaException(e.getMessage());
		}
	}
	
	public static enum ArtifactBelongsTo {
		DELIVERABLE,
		RELEASE,
		SCE,
		AGENT_SESSION,
		/** A BOM ReARM generated itself; never a merge source, never inventory. */
		SYNTHETIC,
	}
	public static enum StripBom {
		TRUE,
		FALSE,
	}

	/**
     * Enum to control how the root component is handled during merge operations in RebomOptions.
     */
    public enum RootComponentMergeMode {
        PRESERVE_UNDER_NEW_ROOT,
        FLATTEN_UNDER_NEW_ROOT
    }

	public static boolean isSanitizedApprovalsSent (Collection<String> approvals, OrganizationData od) {
		boolean isSanitized = true;
		var knownApprovalTypes = od.getApprovalRoles().stream().map(x -> x.id()).collect(Collectors.toUnmodifiableSet());
		Iterator<String> approvalIterator = approvals.iterator();
		while (isSanitized && approvalIterator.hasNext()) {
			String approvalToCheck = approvalIterator.next();
			if (!knownApprovalTypes.contains(approvalToCheck)) isSanitized = false;
		}
		return isSanitized;
	}
	
	/**
	 * Creates a SeveritySourceDto based on vulnerability ID pattern and severity.
	 * 
	 * @param vulnId The vulnerability ID to determine the source from
	 * @param severity The vulnerability severity
	 * @return SeveritySourceDto with appropriate source (NVD for CVE-, GHSA for GHSA-, OTHER for everything else)
	 */
	public static SeveritySourceDto createSeveritySourceDto(String vulnId, VulnerabilitySeverity severity) {
		if (vulnId == null || severity == null) {
			return new SeveritySourceDto(SeveritySource.OTHER, severity != null ? severity : VulnerabilitySeverity.UNASSIGNED);
		}
		
		SeveritySource source;
		if (vulnId.startsWith("CVE-")) {
			source = SeveritySource.NVD;
		} else if (vulnId.startsWith("GHSA-")) {
			source = SeveritySource.GHSA;
		} else {
			source = SeveritySource.OTHER;
		}
		
		return new SeveritySourceDto(source, severity);
	}
	
	/**
	 * Minimizes a PURL by stripping all qualifiers while keeping the core components
	 * (type, namespace, name, version, subpath).
	 *
	 * @param purl The PURL string to minimize
	 * @return Minimized PURL string without qualifiers, or null if input is null or invalid
	 */
	public static String minimizePurl(String purl) {
		if (purl == null || purl.isEmpty() || !purl.startsWith("pkg:")) {
			return null;
		}

		try {
			// Parse the PURL
			PackageURL packageUrl = new PackageURL(purl);

			// Build a new PURL with the same components but without qualifiers
			PackageURLBuilder builder = PackageURLBuilder.aPackageURL()
					.withType(packageUrl.getType())
					.withNamespace(packageUrl.getNamespace())
					.withName(packageUrl.getName())
					.withVersion(packageUrl.getVersion())
					.withSubpath(packageUrl.getSubpath());
			// Note: Not setting qualifiers - they will be empty

			return builder.build().toString();
		} catch (MalformedPackageURLException e) {
			// FDAW-232 3.2.2: a document purl; its refusal is an expected input outcome, so no stack trace.
			log.warn("Failed to parse PURL for minimization: {} ({})", LogSafe.text(purl), LogSafe.text(e.getMessage()));
			return null;
		}
	}

	/**
	 * Canonical qualifier-free PURL identity used as the content-dedup and
	 * analysis-match key for findings: {@link #minimizePurl} reduced to
	 * type/namespace/name/version/subpath. Different scanners emit the same
	 * installed package under qualifier-bearing and bare purls (e.g.
	 * {@code pkg:deb/debian/systemd@257.9-1~deb13u1?arch=amd64&distro=debian-13}
	 * vs the bare {@code pkg:deb/debian/systemd@257.9-1~deb13u1}); keying on the
	 * raw purl treats those as distinct findings and double-counts the same
	 * vulnerability. On a null or unparseable purl this falls back to the raw
	 * value (or "" when null) so non-pkg locators still dedup by their own
	 * string instead of all collapsing into one null bucket.
	 */
	public static String purlIdentity(String purl) {
		String minimized = minimizePurl(purl);
		return minimized != null ? minimized : (purl != null ? purl : "");
	}

	/**
	 * Identity-bearing qualifiers retained by canonicalization, per purl type.
	 * MUST stay in sync with {@code PRESERVED_QUALIFIERS} in rebom's
	 * bomComponentExtractor.ts — rebom computes the canonical form persisted in
	 * {@code sbom_components.canonical_purl}; this mirror only re-derives it for
	 * lookups. julia/swid carry spec-required qualifiers, oci needs the registry
	 * to disambiguate the image, and Linux distro packages (apk/deb/rpm/bitnami)
	 * need {@code distro} so advisory matching can scope to the release branch
	 * (plus rpm {@code epoch}, part of RPM version identity).
	 */
	private static final Map<String, List<String>> CANONICAL_PRESERVED_QUALIFIERS = Map.of(
			"julia", List.of("uuid"),
			"swid", List.of("tag_id"),
			"oci", List.of("repository_url"),
			"apk", List.of("distro"),
			"deb", List.of("distro"),
			"rpm", List.of("distro", "epoch"),
			"bitnami", List.of("distro"));

	/**
	 * Canonicalizes a PURL by stripping the subpath and all qualifiers except the
	 * identity-bearing ones in {@link #CANONICAL_PRESERVED_QUALIFIERS}, matching
	 * the canonical-purl form computed by rebom and persisted in
	 * {@code sbom_components.canonical_purl}. Use this before looking up an
	 * sbom_components row by purl supplied from outside.
	 */
	/**
	 * Encoding-preserving variant of {@link #canonicalizePurl} for callers that
	 * must produce the EXACT byte form rebom persists in
	 * {@code sbom_components.canonical_purl}.
	 *
	 * <p>{@link #canonicalizePurl} round-trips through {@code PackageURL}, whose
	 * {@code toString()} is not byte-identical to packageurl-js: e.g. a Debian
	 * epoch colon comes back {@code %3A} where rebom stores {@code 1:2.5.2-3}
	 * raw. For lookups that only feed an equality probe this is a silent miss;
	 * for the canonical-qualifier sweep it is worse -- string-comparing a
	 * round-tripped form against rebom's form declares correct rows stale and
	 * mints encoding-variant duplicates (observed live on 2026-07-25: 95
	 * duplicate components, 393 repointed mappings, from epoch-colon drift
	 * alone).
	 *
	 * <p>This variant never re-encodes anything: it drops the subpath and the
	 * non-preserved qualifiers by string surgery on the input, so every byte
	 * that survives is a byte the caller supplied. When the input is a
	 * rebom-normalized purl (e.g. {@code artifact_sbom_components.exact_purl}),
	 * the output is byte-identical to what rebom's own canonicalization of it
	 * would produce. Qualifier order is preserved, which for packageurl-js
	 * output is already the spec's sorted order.
	 *
	 * @return the canonical form, or null when the input is not a pkg: purl.
	 */
	public static String canonicalizePurlPreservingEncoding(String purl) {
		if (purl == null || !purl.startsWith("pkg:")) return null;
		String base = purl;
		int hash = base.indexOf('#');
		if (hash >= 0) base = base.substring(0, hash);
		int q = base.indexOf('?');
		if (q < 0) return base;
		String head = base.substring(0, q);
		int slash = head.indexOf('/', 4);
		String type = slash > 4 ? head.substring(4, slash) : null;
		List<String> preserveKeys = type != null ? CANONICAL_PRESERVED_QUALIFIERS.get(type) : null;
		if (preserveKeys == null) return head;
		StringBuilder kept = new StringBuilder();
		for (String pair : base.substring(q + 1).split("&")) {
			int eq = pair.indexOf('=');
			String key = eq >= 0 ? pair.substring(0, eq) : pair;
			if (preserveKeys.contains(key)) {
				if (kept.length() > 0) kept.append('&');
				kept.append(pair);
			}
		}
		return kept.length() > 0 ? head + "?" + kept : head;
	}

	/**
	 * The canonical purl the canonical-form sweep gives a component: the one derived from the purl as uploaded when
	 * that is another identity than {@code canonicalPurl} (rebom lower-cases some names), else {@code canonicalPurl}.
	 */
	public static String correctedCanonicalPurl(String exactPurl, String canonicalPurl) {
		String want = canonicalizePurlPreservingEncoding(exactPurl);
		return null != want && !purlsSemanticallyEqual(want, canonicalPurl) ? want : canonicalPurl;
	}

	/**
	 * A purl without qualifiers and subpath, percent-decoded ({@code +} kept) and in lower case. Only for matching a
	 * component to its own SBOM, where a key may differ in letter case and escapes; never for identity.
	 *
	 * @return the folded form; null, never an exception, when the input is null, no {@code pkg:} purl or has a broken
	 *   escape. Two nulls are no match.
	 */
	public static String purlFoldedCoordinates(String purl) {
		if (null == purl || !purl.startsWith(PURL_SCHEME_PREFIX)) return null;
		try {
			String decoded = URLDecoder.decode(withoutQualifiers(purl).replace("+", "%2B"), StandardCharsets.UTF_8);
			// the decoder's mark for bytes that are no UTF-8: different ones would compare equal
			return decoded.indexOf('\uFFFD') >= 0 ? null : decoded.toLowerCase(Locale.ROOT);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** The purl up to its qualifiers and subpath. */
	public static String withoutQualifiers(String purl) {
		int hash = purl.indexOf('#');
		String base = hash >= 0 ? purl.substring(0, hash) : purl;
		int q = base.indexOf('?');
		return q >= 0 ? base.substring(0, q) : base;
	}

	/**
	 * The legacy key of a release-node purl (SCORE-29 ADR-4): before the fix rebom percent-encoded
	 * a release's group and name twice, so a space reads {@code %2520} where the single-encoded
	 * purl has {@code %20}, and {@code sbom_components.canonical_purl} rows written then carry that
	 * form. Returns the input with every {@code %} of its namespace and name segments written as
	 * {@code %25}, and then every {@code :} of the namespace written as {@code %253A} and every
	 * {@code /} inside it as {@code %252F} (ADR-6: packageurl-js keeps those two raw in a namespace,
	 * while the pre-fix rebom had already encoded them before packageurl-js encoded the {@code %}
	 * again). The namespace is everything before the last {@code /} of the segments, the name the
	 * part after it. The type, version, qualifiers and subpath are left byte for byte. Empty when
	 * the input is not a {@code pkg:} purl or nothing would change (no {@code %} in the segments
	 * and no {@code :} or {@code /} in the namespace). String surgery only, like
	 * {@link #canonicalizePurlPreservingEncoding}: nothing is decoded or re-encoded.
	 */
	public static Optional<String> doubleEncodedNamespaceNameVariant(String canonicalPurl) {
		if (canonicalPurl == null || !canonicalPurl.startsWith("pkg:")) return Optional.empty();
		int end = canonicalPurl.length();
		int hash = canonicalPurl.indexOf('#');
		if (hash >= 0) end = hash;
		int q = canonicalPurl.indexOf('?');
		if (q >= 0 && q < end) end = q;
		int typeSlash = canonicalPurl.indexOf('/', 4);
		if (typeSlash < 0 || typeSlash >= end) return Optional.empty();
		int segmentsEnd = end;
		int at = canonicalPurl.lastIndexOf('@', end - 1);
		if (at > typeSlash && at > canonicalPurl.lastIndexOf('/', end - 1)) segmentsEnd = at;
		String segments = canonicalPurl.substring(typeSlash + 1, segmentsEnd);
		int nameSlash = segments.lastIndexOf('/');
		String legacyName = segments.substring(nameSlash + 1).replace("%", "%25");
		String legacySegments = legacyName;
		if (nameSlash >= 0) {
			String legacyNamespace = segments.substring(0, nameSlash).replace("%", "%25")
					.replace(":", "%253A").replace("/", "%252F");
			legacySegments = legacyNamespace + "/" + legacyName;
		}
		if (legacySegments.equals(segments)) return Optional.empty();
		return Optional.of(canonicalPurl.substring(0, typeSlash + 1) + legacySegments
				+ canonicalPurl.substring(segmentsEnd));
	}

	/**
	 * Whether two canonical purls denote the same identity once percent-encoding
	 * differences are decoded away -- i.e. same type/namespace/name/version and
	 * the same qualifier map. Guard for repair paths: an encoding-variant pair
	 * ({@code 1:2.5.2-3} vs {@code 1%3A2.5.2-3}) must count as EQUAL, or the
	 * repair manufactures the very duplicates it exists to remove. Unparseable
	 * input compares equal only byte-for-byte (never treat what we cannot parse
	 * as repairable).
	 */
	/**
	 * Whether two purls share the same COORDINATES -- type/namespace/name/version
	 * -- ignoring qualifiers and subpath entirely (and tolerating encoding
	 * variants; raw {@code +} is pre-normalized like in
	 * {@link #purlsSemanticallyEqual}).
	 *
	 * <p>Scope: LICENSE STAMPING ONLY. License metadata is qualifier-invariant --
	 * the distro branch or registry does not change what license a package
	 * carries -- so the enrichment stamp may legitimately cross qualifier
	 * variants: a stripped-era stored canonical ({@code pkg:oci/node@latest})
	 * must be stampable from a fresh qualifier-bearing parse
	 * ({@code pkg:oci/node@latest?repository_url=...}). Diagnosed live
	 * 2026-07-26: a 63k un-enriched backlog whose oldest components' BOMs were
	 * all COMPLETED -- pulled every tick, stamping zero rows, because the
	 * stricter comparator (rightly, for its own purpose) treats a missing
	 * preserved qualifier as a different identity.
	 *
	 * <p>Do NOT use this for identity repair or advisory-matching logic --
	 * there, qualifiers are load-bearing and {@link #purlsSemanticallyEqual}
	 * (or byte equality) is the correct comparator.
	 */
	public static boolean purlsSameCoordinates(String a, String b) {
		if (a == null || b == null) return java.util.Objects.equals(a, b);
		if (a.equals(b)) return true;
		try {
			PackageURL pa = new PackageURL(a.replace("+", "%2B"));
			PackageURL pb = new PackageURL(b.replace("+", "%2B"));
			return java.util.Objects.equals(pa.getType(), pb.getType())
					&& java.util.Objects.equals(pa.getNamespace(), pb.getNamespace())
					&& java.util.Objects.equals(pa.getName(), pb.getName())
					&& java.util.Objects.equals(pa.getVersion(), pb.getVersion());
		} catch (MalformedPackageURLException e) {
			return false;
		}
	}

	public static boolean purlsSemanticallyEqual(String a, String b) {
		if (a == null || b == null) return java.util.Objects.equals(a, b);
		if (a.equals(b)) return true;
		try {
			// Raw '+' is normalized to %2B before parsing. The purl spec gives '+'
			// no space semantics, but URL decoders disagree on it, and rebom's own
			// persisted canonicals carry BOTH forms across eras (measured live:
			// 12.4%2Bdeb12u13 vs 12.2.0-14+deb12u1). Pre-normalizing both sides
			// makes the comparison independent of which era wrote the row and of
			// how the parser treats a bare '+'.
			PackageURL pa = new PackageURL(a.replace("+", "%2B"));
			PackageURL pb = new PackageURL(b.replace("+", "%2B"));
			return java.util.Objects.equals(pa.getType(), pb.getType())
					&& java.util.Objects.equals(pa.getNamespace(), pb.getNamespace())
					&& java.util.Objects.equals(pa.getName(), pb.getName())
					&& java.util.Objects.equals(pa.getVersion(), pb.getVersion())
					&& java.util.Objects.equals(
							pa.getQualifiers() == null ? Map.of() : pa.getQualifiers(),
							pb.getQualifiers() == null ? Map.of() : pb.getQualifiers());
		} catch (MalformedPackageURLException e) {
			return false;
		}
	}

	/**
	 * Hashable counterpart of {@link #purlsSemanticallyEqual}: purls that compare
	 * equal there (same type/namespace/name/version and qualifier map, encoding
	 * variants and subpath ignored) produce the same key, so a lookup can go
	 * through a map instead of a pairwise scan. The key is an opaque index value,
	 * not a purl to persist or display.
	 *
	 * @return the key, or null when the input is not a parseable pkg: purl.
	 */
	public static String purlSemanticKey(String purl) {
		if (purl == null || !purl.startsWith(PURL_SCHEME_PREFIX)) return null;
		try {
			// Same raw '+' pre-normalization as purlsSemanticallyEqual.
			PackageURL p = new PackageURL(purl.replace("+", "%2B"));
			PackageURLBuilder builder = PackageURLBuilder.aPackageURL()
					.withType(p.getType())
					.withNamespace(p.getNamespace())
					.withName(p.getName())
					.withVersion(p.getVersion());
			if (p.getQualifiers() != null) p.getQualifiers().forEach(builder::withQualifier);
			return builder.build().canonicalize();
		} catch (MalformedPackageURLException e) {
			return null;
		}
	}

	/**
	 * Version-agnostic identity key of a purl: type, namespace and name only. Version, every qualifier
	 * (the identity-bearing ones of CANONICAL_PRESERVED_QUALIFIERS included) and subpath are dropped.
	 * Used to recognise a release's own package at any version (TPF-146). An opaque key, never a purl
	 * to persist or display. Quiet: null, no log, when the input is not a parseable pkg: purl
	 * (a CPE canonical included).
	 */
	public static String purlVersionlessKey(String purl) {
		if (purl == null || !purl.startsWith(PURL_SCHEME_PREFIX)) return null;
		try {
			// Same raw '+' pre-normalization as purlSemanticKey.
			PackageURL p = new PackageURL(purl.replace("+", "%2B"));
			return PackageURLBuilder.aPackageURL()
					.withType(p.getType())
					.withNamespace(p.getNamespace())
					.withName(p.getName())
					.build().canonicalize();
		} catch (MalformedPackageURLException e) {
			return null;
		}
	}

	/**
	 * Every spelling a stored {@code sbom_components.canonical_purl} can have for
	 * the identity of {@code purl}. Writers disagree only on the version: rebom
	 * (packageurl-js) keeps {@code +} and an epoch {@code :} raw, PackageURL
	 * writes them {@code %2B} / {@code %3A}, and rebom rows of an older era carry
	 * {@code %2B} next to a raw {@code :}. Built from {@link #canonicalizePurl},
	 * rebom's spelling first; empty when the purl does not parse.
	 */
	public static List<String> canonicalPurlSpellings(String purl) {
		String canonical = canonicalizePurl(purl);
		if (canonical == null) return List.of();
		// Everything before the first raw '@' is type/namespace/name, where
		// PackageURL encodes '@' itself; the version runs to '?' or the end.
		int at = canonical.indexOf('@');
		if (at < 0) return List.of(canonical);
		int q = canonical.indexOf('?', at);
		String head = canonical.substring(0, at + 1);
		String version = q < 0 ? canonical.substring(at + 1) : canonical.substring(at + 1, q);
		String tail = q < 0 ? "" : canonical.substring(q);
		Set<String> spellings = new LinkedHashSet<>();
		for (String plus : List.of("+", "%2B")) {
			for (String colon : List.of(":", "%3A")) {
				spellings.add(head + version.replace("%2B", plus).replace("%3A", colon) + tail);
			}
		}
		return List.copyOf(spellings);
	}

	public static String canonicalizePurl(String purl) {
		if (purl == null || purl.isEmpty() || !purl.startsWith("pkg:")) {
			return null;
		}
		try {
			PackageURL packageUrl = new PackageURL(purl);
			PackageURLBuilder builder = PackageURLBuilder.aPackageURL()
					.withType(packageUrl.getType())
					.withNamespace(packageUrl.getNamespace())
					.withName(packageUrl.getName())
					.withVersion(packageUrl.getVersion());
			List<String> preserveKeys = CANONICAL_PRESERVED_QUALIFIERS.get(packageUrl.getType());
			Map<String, String> qualifiers = packageUrl.getQualifiers();
			if (preserveKeys != null && qualifiers != null) {
				for (String key : preserveKeys) {
					String value = qualifiers.get(key);
					if (value != null) builder.withQualifier(key, value);
				}
			}
			return builder.build().toString();
		} catch (MalformedPackageURLException e) {
			// FDAW-232 3.2.2: a document purl; its refusal is an expected input outcome, so no stack trace.
			log.warn("Failed to parse PURL for canonicalization: {} ({})", LogSafe.text(purl), LogSafe.text(e.getMessage()));
			return null;
		}
	}

	/** Scheme prefix every purl carries, per the purl spec. */
	public static final String PURL_SCHEME_PREFIX = "pkg:";

	/**
	 * Whether a string is shaped like a purl, i.e. carries the purl scheme.
	 * A cheap prefix test, not a parse -- {@link #canonicalizePurl} still
	 * returns null for a well-prefixed but malformed purl.
	 */
	public static boolean isPurl(String value) {
		return value != null && value.startsWith(PURL_SCHEME_PREFIX);
	}

	/**
	 * {@code purl} as a {@link PackageURL}; null when it is not a pkg: purl or
	 * does not parse. Parsed as written: a raw {@code +} stays a {@code +}
	 * (unlike {@link #purlsSemanticallyEqual}, which encodes it first).
	 */
	public static PackageURL parsePurlOrNull(String purl) {
		if (!isPurl(purl)) return null;
		try {
			return new PackageURL(purl);
		} catch (MalformedPackageURLException e) {
			return null;
		}
	}

	/**
	 * Escapes SQL LIKE wildcards ({@code %}, {@code _}) and the escape
	 * character itself so the input matches literally under {@code ESCAPE '\'}.
	 * Backslash is escaped first, or it would double-escape the escapes the
	 * later replacements add.
	 */
	public static String escapeSqlLikeLiteral(String value) {
		if (value == null) return "";
		return value.replace("\\", "\\\\")
				.replace("%", "\\%")
				.replace("_", "\\_");
	}

	/**
	 * The bare type/namespace/name coordinate of a purl, with version,
	 * qualifiers and subpath all dropped -- {@code pkg:npm/lodash@4.17.21?foo=bar}
	 * becomes {@code pkg:npm/lodash}.
	 *
	 * <p>This is the anchor for a version-agnostic search: canonical purls are
	 * stored as {@code <coordinate>@<version>[?qualifiers]}, so the coordinate
	 * plus an {@code '@'} is a safe prefix for "every version of this package".
	 * Qualifiers are deliberately dropped rather than preserved (unlike
	 * {@link #canonicalizePurl}) because they sort *after* the version in a
	 * purl, so keeping them would break the prefix.
	 *
	 * @return the coordinate, or null if {@code purl} is not a parseable purl
	 */
	public static String purlCoordinateBase(String purl) {
		if (!isPurl(purl)) {
			return null;
		}
		try {
			PackageURL packageUrl = new PackageURL(purl);
			return PackageURLBuilder.aPackageURL()
					.withType(packageUrl.getType())
					.withNamespace(packageUrl.getNamespace())
					.withName(packageUrl.getName())
					.build().toString();
		} catch (MalformedPackageURLException e) {
			log.warn("Failed to parse PURL for coordinate base: {}", purl, e);
			return null;
		}
	}

	/**
	 * The version component of a purl, or null when the purl carries none
	 * (or does not parse). Lets callers distinguish "this purl pins a version"
	 * from "this purl names a package" without re-implementing purl parsing.
	 *
	 * @return the version, or null if absent or {@code purl} does not parse
	 */
	public static String purlVersion(String purl) {
		if (!isPurl(purl)) {
			return null;
		}
		try {
			return new PackageURL(purl).getVersion();
		} catch (MalformedPackageURLException e) {
			log.warn("Failed to parse PURL for version extraction: {}", purl, e);
			return null;
		}
	}
}
