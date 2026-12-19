/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.ws;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.reliza.service.ApiKeyAccessService;
import io.reliza.service.ApiKeyService;
import io.reliza.service.ApiTokenService;
import io.reliza.service.CliSessionService;
import io.reliza.service.TeaHostAssignmentService;
import io.reliza.ws.tea.TeaHostGateFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.TaskExecutor;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Configuration
@EnableAutoConfiguration
@EnableConfigurationProperties(RelizaConfigProps.class)
@SpringBootApplication
@EnableAsync
@EnableWebSecurity
@EnableMethodSecurity
@ComponentScan({"io.reliza.model", "io.reliza.ws", "io.reliza.repositories", "io.reliza.service", "io.reliza.common", "io.reliza.ws.tea"})
@EnableJpaRepositories("io.reliza.repositories")
@EnableTransactionManagement
@EntityScan("io.reliza.model") 
public class App {

	@Autowired
	private CliSessionService cliSessionService;

	@Autowired
	private ApiKeyAccessService apiKeyAccessService;

	@Autowired
	private io.reliza.service.FederatedTrustRuleService federatedTrustRuleService;
	
	private static final Logger log = LoggerFactory.getLogger(App.class);

	private RelizaConfigProps relizaConfigProps;

	@Autowired
    public void setProps(RelizaConfigProps relizaConfigProps) {
        this.relizaConfigProps = relizaConfigProps;
    }
	
	public static void main(String[] args) {
		SpringApplication.run(App.class, args);
	}

	@Bean
	public RestTemplate restTemplate(RestTemplateBuilder builder) {
	   // Do any additional configuration here
	   return builder.build();
	}

	/**
	 * Default WebClient bean. Spring Boot 4 stopped auto-configuring
	 * both WebClient and WebClient.Builder when the primary web stack
	 * is Spring MVC (we keep WebClient around for outbound calls only).
	 * Construct directly via WebClient.builder() so consumers that
	 * @Autowire a bare WebClient (DTrackService etc.) keep working.
	 */
	@Bean
	public org.springframework.web.reactive.function.client.WebClient defaultWebClient() {
		return org.springframework.web.reactive.function.client.WebClient.builder().build();
	}

	/**
	 * Loosen Jackson 3's default CREATOR visibility from PUBLIC_ONLY to
	 * NON_PRIVATE. Lombok's @Builder generates a package-private
	 * @AllArgsConstructor on every @Data @Builder DTO; under the
	 * Jackson 2 defaults Spring Boot 3 shipped, those were findable via
	 * parameter-name binding, but Jackson 3 tightened the default and
	 * the same DTOs now fail to deserialize at the HTTP/GraphQL boundary
	 * with "no Creators ... exist". Annotating every DTO with
	 * @NoArgsConstructor would touch ~30 files; one global mapper tweak
	 * is the smaller surface change.
	 */
	@Bean
	public org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer relaxCreatorVisibilityCustomizer() {
		return builder -> builder.changeDefaultVisibility(vc -> vc.withCreatorVisibility(
				com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.NON_PRIVATE));
	}

	/**
	 * JWT decoder for the resource server. Beyond Spring's defaults (signature via
	 * jwk-set-uri, issuer + exp/nbf), this pins the token's authorized party
	 * ({@code azp}) to an allowlist of trusted Keycloak clients (default
	 * {@code login-app}). Without it, the resource server accepts ANY token the
	 * realm signed — i.e. a token minted for a different client in the same realm
	 * would be honoured (cross-client token replay). The allowlist is configurable
	 * via {@code relizaprops.jwtAllowedAzp} (CSV) so additional first-party clients
	 * can be added without a code change. Keys are loaded from jwk-set-uri (matching
	 * the prior auto-config behaviour) rather than doing OIDC discovery against the
	 * public issuer, which isn't reachable internally.
	 */
	@Bean
	public JwtDecoder jwtDecoder(
			@Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuerUri,
			@Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwkSetUri,
			@Value("${relizaprops.jwtAllowedAzp:login-app}") String allowedAzpCsv,
			@Value("${relizaprops.jwtValidateAudience:false}") boolean validateAudience,
			@Value("${relizaprops.jwtAudience:rearm-backend}") String audience) {
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
		java.util.Set<String> allowedAzp = parseCsvSet(allowedAzpCsv);
		java.util.List<OAuth2TokenValidator<Jwt>> validators = new java.util.ArrayList<>();
		validators.add(JwtValidators.createDefaultWithIssuer(issuerUri));
		validators.add(buildAzpValidator(allowedAzp));
		// Audience validation is OFF by default and must only be enabled once Keycloak
		// is issuing tokens with this audience (the oidc-audience-mapper on login-app) —
		// enabling it before the mapper is live would reject every token (lockout).
		if (validateAudience) {
			validators.add(buildAudienceValidator(audience));
		}
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
		log.info("JWT resource-server decoder configured (issuer={}, azp allowlist={}, validateAudience={}, audience={})",
				issuerUri, allowedAzp, validateAudience, validateAudience ? audience : "n/a");
		return decoder;
	}

	/** Parse a comma-separated value into a trimmed, non-empty set. */
	static java.util.Set<String> parseCsvSet(String csv) {
		java.util.Set<String> out = new java.util.HashSet<>();
		if (csv != null) {
			for (String s : csv.split(",")) {
				String t = s.trim();
				if (!t.isEmpty()) out.add(t);
			}
		}
		return out;
	}

	/**
	 * Validator that requires the token's {@code azp} (authorized party — the client
	 * the token was issued to) to be in {@code allowedAzp}. A missing/blank azp or a
	 * value outside the allowlist fails validation.
	 */
	static OAuth2TokenValidator<Jwt> buildAzpValidator(java.util.Set<String> allowedAzp) {
		return new JwtClaimValidator<String>("azp", azp -> azp != null && allowedAzp.contains(azp));
	}

	/**
	 * Validator that requires the token's {@code aud} (audience) to contain
	 * {@code expectedAudience} — i.e. the token was issued *for this API*. Requires
	 * Keycloak to add the audience (the login-app oidc-audience-mapper); gated off by
	 * default via {@code relizaprops.jwtValidateAudience} so it is only switched on
	 * once the mapper is live.
	 */
	static OAuth2TokenValidator<Jwt> buildAudienceValidator(String expectedAudience) {
		return new JwtClaimValidator<java.util.List<String>>("aud",
				aud -> aud != null && aud.contains(expectedAudience));
	}

	/**
	 * Security for machine-to-machine paths that authenticate every request themselves:
	 * the programmatic GraphQL endpoint ({@link ProgrammaticGraphQlConfig#PATH}, API key
	 * checked inside the resolvers), the programmatic artifact downloads
	 * ({@link ArtifactWs#PROGRAMMATIC_ARTIFACT_PATTERN}, key verified in the handler before any
	 * lookup), the token, schema and device endpoints, and the webhook intake (HMAC-SHA256 via
	 * X-Hub-Signature-256, verified by the controller before any state mutation; GitHub can
	 * carry no CSRF cookie anyway). The chain is stateless: no session is created, no CSRF
	 * token is required, and the OAuth2 resource server does not run (a key caller never sees
	 * a bearer-token 401 page).
	 *
	 * <p>{@link RateLimitingFilter} runs first on every path of this chain, in front of the
	 * authentication filter, so a refused or flooding caller is counted before any credential is
	 * verified (TPF-26).
	 *
	 * <p>The upload key check ({@link UploadCheckController#PATH}, TPF-280) is on this chain too: the UI nginx asks it
	 * before it reads a large upload to the GraphQL endpoint, and the limiter and the authentication filter answer it as
	 * they answer that endpoint. {@link UploadCheckFilter} runs in front of the limiter on that path only and puts the
	 * answer into the form nginx relays (a marker header, a 429 as 401 with the real status and body in headers).
	 * The error dispatch of that path ({@link #isUploadCheckErrorDispatch}, TPF-287 D14) belongs to this chain too, so a
	 * fault of the check reaches nginx with its own status (500 for an exception, the sent status for a refused method)
	 * and not as the browser chain's 401; the error dispatch of every other path of this chain still goes to the
	 * browser chain.
	 *
	 * <p>{@link ProgrammaticAuthenticationFilter} runs on the GraphQL endpoint and on the artifact
	 * downloads: it verifies a ReARM bearer access token (key exchange, CLI session, federated
	 * exchange) and, since TPF-27, an HTTP Basic key credential too (deprecated, still admitted), so
	 * the resolvers and the handlers on these paths only see verified keys. The artifact downloads take no IdP user JWT (they never served one, TPF-13): the
	 * browser downloads on the manual pair /api/manual/v1/artifact/**, which stays on the browser
	 * chain below with its bearer-token filter.
	 *
	 * <p>The legacy /graphql endpoint ({@link LegacyGraphqlBasicFilter#PATH}) stays on the browser chain below, where
	 * {@link LegacyGraphqlBasicFilter} (TPF-29) runs after the limiter and verifies a Basic key credential with the same
	 * {@link BasicKeyVerifier} as this chain, so the resolvers there see only verified keys too; the UI's IdP JWT and an
	 * anonymous call pass it untouched.
	 *
	 * <p>A path under /api/programmatic/v1/ that this matcher does not name falls to the browser chain below, which has no
	 * permit for the prefix (TPF-54): a new endpoint under the prefix needs authentication there until it is added to this
	 * matcher.
	 */
	@Bean
	@Order(1)
	public SecurityFilterChain programmaticFilterChain(HttpSecurity http, ApiTokenService apiTokenService, ApiKeyService apiKeyService,
			RateLimitingFilter rateLimitingFilter) throws Exception {
		http
			// TPF-287 D14: the error dispatch of the upload key check stays here, so a fault of the check is answered as a
			// fault (Spring Boot's error page with its status), not with the browser chain's 401 nginx would relay
			.securityMatchers(m -> m.requestMatchers(ProgrammaticGraphQlConfig.PATH, ProgrammaticTokenController.PATH,
					ProgrammaticSchemaController.PATH, DeviceAuthorizationController.DEVICE_CODE_PATH, DeviceAuthorizationController.REVOKE_PATH,
					"/api/programmatic/v1/webhook/**", ArtifactWs.PROGRAMMATIC_ARTIFACT_PATTERN, UploadCheckController.PATH)
					.requestMatchers(App::isUploadCheckErrorDispatch))
			.csrf(c -> c.disable())
			.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			// bearer access tokens and Basic key credentials are verified here (TPF-27), every other credential is a 401
			.addFilterBefore(new ProgrammaticAuthenticationFilter(apiTokenService, apiKeyService, apiKeyAccessService, cliSessionService, federatedTrustRuleService), AuthorizationFilter.class)
			// TPF-26: every request on this chain is counted before any credential is verified (bearers by key, Basic by its canonical key id)
			.addFilterBefore(rateLimitingFilter, ProgrammaticAuthenticationFilter.class)
			// TPF-280: on the upload key check only, in front of the limiter, so its 429 is relayable as well
			.addFilterBefore(new UploadCheckFilter(), RateLimitingFilter.class)
			.authorizeHttpRequests(authz -> authz.anyRequest().permitAll()); // per-operation auth in the resolvers
		return http.build();
	}

	/**
	 * Security for the TEA API (task TEA-3), between the programmatic chain and the browser chain. Stateless, no
	 * CSRF, no OAuth2 resource server: the token endpoint authenticates its own client credentials, and the TEA
	 * authentication filter only classifies the caller (anonymous, invalid token, valid EXTERNAL key token) for the
	 * controllers, which authorize per object. The instance discovery document /.well-known/tea is public and
	 * served here too (task TEA-6), so a client that sends its token everywhere never fails discovery; the filter
	 * skips it. The rate limiter runs after the filter so it can key authenticated callers by key.
	 */
	@Bean
	@Order(2)
	public SecurityFilterChain teaFilterChain(HttpSecurity http, ApiTokenService apiTokenService, ApiKeyService apiKeyService,
			RateLimitingFilter rateLimitingFilter) throws Exception {
		http
			// the error dispatch of a /tea request belongs here too: a status a TEA handler sends (the 404 of an unknown
			// path) is rendered through /error, which the browser chain would answer with the resource server's 401 for
			// an anonymous caller -- telling a TEA client to authenticate for a missing page
			.securityMatchers(m -> m.requestMatchers(TEA_API_PATHS, WELL_KNOWN_TEA).requestMatchers(App::isTeaErrorDispatch))
			.csrf(c -> c.disable())
			.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.addFilterBefore(new io.reliza.ws.tea.TeaAuthenticationFilter(apiTokenService, apiKeyService), AuthorizationFilter.class)
			// the error dispatch of a TEA URI is answered with a body that is not a TEA error (task TEA-6, decision 16)
			.addFilterBefore(new io.reliza.ws.tea.TeaErrorDispatchFilter(), io.reliza.ws.tea.TeaAuthenticationFilter.class)
			.addFilterAfter(rateLimitingFilter, AuthorizationFilter.class)
			// the token endpoint authenticates itself; TEA controllers authorize per object; the discovery document is public
			.authorizeHttpRequests(authz -> authz.anyRequest().permitAll());
		return http.build();
	}

	private static final PathPattern UPLOAD_CHECK_PATTERN = PathPatternParser.defaultInstance.parse(UploadCheckController.PATH);

	/**
	 * The error dispatch of a request whose original path is the upload key check ({@link UploadCheckController#PATH}),
	 * read as the chains read a path ({@link #chainPathOf}): within the application, each segment decoded and without
	 * path parameters (TPF-287, D14). The programmatic chain claims it, so a fault of the check reaches nginx with its own
	 * status. False for every other dispatch type, for any other original path (the other paths of the programmatic
	 * chain included), and for a missing original URI or one that is not a text.
	 */
	static boolean isUploadCheckErrorDispatch(HttpServletRequest request) {
		if (request.getDispatcherType() != DispatcherType.ERROR) return false;
		Object original = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
		return original instanceof String uri && chainPathOf(uri, request.getContextPath()).filter(UPLOAD_CHECK_PATTERN::matches).isPresent();
	}

	/** The TEA API: bare /tea and everything under /tea/ (task TEA-3). */
	static final String TEA_API_PATHS = "/tea/**";
	/** The instance TEA discovery document (task TEA-6). */
	static final String WELL_KNOWN_TEA = "/.well-known/tea";
	private static final PathPattern TEA_API_PATTERN = PathPatternParser.defaultInstance.parse(TEA_API_PATHS);
	private static final PathPattern WELL_KNOWN_TEA_PATTERN = PathPatternParser.defaultInstance.parse(WELL_KNOWN_TEA);

	/**
	 * A request URI (getRequestURI, or the original URI of an error dispatch) read as the TEA chain's matcher and
	 * Spring MVC read it (task TEA-6 round 4, T-5): the path within the application, each segment percent-decoded
	 * and stripped of its path parameters, so /%74ea/x and /tea;x=1/x are both the path /tea/x. Empty when the URI
	 * does not decode, which the container refuses before any filter runs.
	 */
	public static Optional<PathContainer> chainPathOf(String uri, String contextPath) {
		if (null == uri) return Optional.empty();
		try {
			return Optional.of(RequestPath.parse(uri, null == contextPath ? "" : contextPath).pathWithinApplication());
		} catch (IllegalArgumentException e) {
			log.error("A request URI that does not decode reached the TEA path test", e);
			return Optional.empty();
		}
	}

	/** Whether a path read by {@link #chainPathOf} is the TEA API's, /tea/** (the discovery document is not). */
	public static boolean isTeaApiPath(PathContainer path) {
		return TEA_API_PATTERN.matches(path);
	}

	/**
	 * A path the TEA chain serves: the TEA API (/tea/**, bare /tea included) or the discovery document, read as the
	 * chain reads it ({@link #chainPathOf}). The one TEA path test: the rate limiter answers its refusal on these
	 * paths as the chain does (task TEA-6, decision 16), their error dispatches belong to the chain, and the TEA
	 * authentication filter classifies the API's.
	 */
	public static boolean isTeaUri(String uri, String contextPath) {
		return chainPathOf(uri, contextPath).filter(p -> isTeaApiPath(p) || WELL_KNOWN_TEA_PATTERN.matches(p)).isPresent();
	}

	/** Whether a request (its own dispatch) is on a TEA path ({@link #isTeaUri(String, String)}). */
	public static boolean isTeaUri(HttpServletRequest request) {
		return isTeaUri(request.getRequestURI(), request.getContextPath());
	}

	/** The error dispatch of a request whose original path is a TEA path ({@link #isTeaUri(String, String)}). */
	static boolean isTeaErrorDispatch(HttpServletRequest request) {
		if (request.getDispatcherType() != jakarta.servlet.DispatcherType.ERROR) return false;
		Object original = request.getAttribute(jakarta.servlet.RequestDispatcher.ERROR_REQUEST_URI);
		return original instanceof String uri && isTeaUri(uri, request.getContextPath());
	}

	/**
	 * The custom-host gate's own TEA path test (TPF-142, architecture D12, F-11): {@link #isTeaUri} on
	 * a path with no dot segment. {@link #chainPathOf} decodes each segment but resolves no {@code .}
	 * or {@code ..}, so /tea/../graphql is /tea/** to isTeaUri while the container maps it to
	 * /graphql; Spring Security's StrictHttpFirewall (with FirewallRejectionHandler, 400) refuses such
	 * spellings first on every host, and this test keeps the custom-host promise whatever a later
	 * firewall setting allows. A decoded segment that carries a slash or a backslash (an encoded
	 * separator) is refused too. isTeaUri itself is unchanged.
	 */
	public static boolean isNormalizedTeaUri(String uri, String contextPath) {
		return chainPathOf(uri, contextPath).filter(p -> !hasUnsafeSegment(p))
				.filter(p -> isTeaApiPath(p) || WELL_KNOWN_TEA_PATTERN.matches(p)).isPresent();
	}

	/** Whether a request (its own dispatch) is on a normalised TEA path ({@link #isNormalizedTeaUri(String, String)}). */
	public static boolean isNormalizedTeaUri(HttpServletRequest request) {
		return isNormalizedTeaUri(request.getRequestURI(), request.getContextPath());
	}

	/** The error dispatch of a request whose original path is a normalised TEA path ({@link #isNormalizedTeaUri(String, String)}). */
	public static boolean isNormalizedTeaErrorDispatch(HttpServletRequest request) {
		if (request.getDispatcherType() != DispatcherType.ERROR) return false;
		Object original = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
		return original instanceof String uri && isNormalizedTeaUri(uri, request.getContextPath());
	}

	/** A decoded segment (path parameters stripped) that is {@code .} or {@code ..}, or that carries a slash or a backslash. */
	private static boolean hasUnsafeSegment(PathContainer path) {
		for (PathContainer.Element e : path.elements()) {
			if (e instanceof PathContainer.PathSegment seg) {
				String v = seg.valueToMatch();
				if (".".equals(v) || "..".equals(v) || v.indexOf('/') >= 0 || v.indexOf('\\') >= 0) return true;
			}
		}
		return false;
	}

	/**
	 * The custom-host gate (TPF-142, architecture D12): ahead of every security chain (Boot registers
	 * springSecurityFilterChain at -100), on the request and error dispatches, for every URL.
	 */
	@Bean
	public FilterRegistrationBean<TeaHostGateFilter> teaHostGateFilter(TeaHostAssignmentService teaHostAssignmentService) {
		FilterRegistrationBean<TeaHostGateFilter> reg = new FilterRegistrationBean<>(new TeaHostGateFilter(teaHostAssignmentService));
		reg.setOrder(Ordered.HIGHEST_PRECEDENCE);
		reg.addUrlPatterns("/*");
		reg.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
		reg.setName("teaHostGateFilter");
		return reg;
	}

	@Bean
	public SecurityFilterChain filterChain(HttpSecurity http, RateLimitingFilter rateLimitingFilter, ApiKeyService apiKeyService) throws Exception {
	  http
	  .csrf(c -> c
			.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
			.csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
	  )
	  .oauth2ResourceServer(
		    oauth2 -> oauth2.jwt(Customizer.withDefaults())
		)
	  	.logout(l -> l
	  		.permitAll().logoutUrl("/v1/logoutMain").logoutSuccessHandler(new LogoutSuccessHandler() {
				@Override
				public void onLogoutSuccess(HttpServletRequest request, HttpServletResponse response,
						Authentication authentication) throws IOException, ServletException {
					log.info("***onLogoutSuccess***");
					
				}
	        })
	  	)
	  	.authorizeHttpRequests(authz -> authz
	  				.requestMatchers(LegacyGraphqlBasicFilter.PATH).permitAll() // has granular per-query auth; Basic verified by LegacyGraphqlBasicFilter
	  				.requestMatchers("/api/manual/v1/fetchCsrf").permitAll()
					.requestMatchers("/api/healthCheck").permitAll()
					.requestMatchers("/api/agents/**").permitAll() // public agent-orientation discovery
					.requestMatchers(BrandingController.PATH + "/**").permitAll() // public branding the UI reads before login
	  				.anyRequest().authenticated());
    	// Place rate limiting after JWT auth so SecurityContext is populated
    	http.addFilterAfter(rateLimitingFilter, BearerTokenAuthenticationFilter.class);
    	// TPF-29: a Basic key credential on /graphql is verified behind the limiter and before authorization, as on the
    	// programmatic chain; the permitAll above and this filter's matcher read the same PATH constant
    	http.addFilterAfter(new LegacyGraphqlBasicFilter(apiKeyService, apiKeyAccessService), RateLimitingFilter.class);
    	return http.build();
	}

	/**
	 * The pool that runs every {@code @Scheduled} job. MUST be declared
	 * explicitly in this app: the {@code scheduledExecutorService} bean below
	 * makes Spring Boot's {@code TaskSchedulingAutoConfiguration} back off
	 * ({@code @ConditionalOnMissingBean} covers {@code ScheduledExecutorService}),
	 * so the auto-configured scheduler that
	 * {@code spring.task.scheduling.pool.size} configures is never created.
	 * Without this bean, {@code ScheduledAnnotationBeanPostProcessor} finds no
	 * {@code TaskScheduler} and no unambiguous {@code ScheduledExecutorService}
	 * (DGS contributes a second one), so it silently creates its own local
	 * single-thread default for ALL {@code @Scheduled} work -- observed in
	 * prod as every scheduled job serialized onto one generic
	 * {@code pool-4-thread-1} thread, where a ~40-min finding_change_events
	 * boot backfill froze the release-metrics tick, SBOM reconciles,
	 * notifications and every other scheduled subsystem, while
	 * {@code pool.size: 3} in application.yaml silently did nothing.
	 *
	 * <p>{@code @Scheduled} resolution prefers a {@link TaskScheduler} bean
	 * over a {@code ScheduledExecutorService}, so declaring this pool routes
	 * all scheduled jobs here deterministically; the finalizer executor below
	 * stays dedicated to {@code ReleaseFinalizerService}. The pool size keys
	 * off the same property/env var application.yaml documents, so ops tuning
	 * keeps one knob. Thread naming ({@code scheduling-N}) is load-bearing
	 * for ops: it's how a thread dump proves which pool scheduled work runs
	 * on -- keep it. No explicit {@code initialize()}: Spring calls
	 * {@code afterPropertiesSet()} on the bean, and initializing twice
	 * creates and orphans an extra executor.
	 */
	@Bean
	public TaskScheduler taskScheduler(@Value("${spring.task.scheduling.pool.size:3}") int poolSize) {
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		scheduler.setPoolSize(poolSize);
		scheduler.setThreadNamePrefix("scheduling-");
		return scheduler;
	}

	/**
	 * Default executor for unqualified {@code @Async} methods (vuln-analysis
	 * fan-out, download logging, KEV recompute fan-out, etc.). Declared
	 * explicitly because the resolution was otherwise accidental twice over:
	 * Boot's {@code applicationTaskExecutor} backs off (other {@code Executor}
	 * beans exist), so before this bean the only {@code TaskExecutor}-typed
	 * bean was {@code autoIntegrateExecutor} -- every unqualified
	 * {@code @Async} method silently ran on auto-integrate's 2-3 threads and
	 * inherited its {@code DiscardPolicy} (silent drops under load). And since
	 * {@link ThreadPoolTaskScheduler} above is itself a {@code TaskExecutor},
	 * adding it would have made by-type resolution ambiguous and flipped the
	 * default to an UNBOUNDED {@code SimpleAsyncTaskExecutor} (thread per
	 * task). {@code @Primary} makes {@code @Async}'s by-type lookup resolve
	 * here deterministically, and the default becomes deliberate: bounded,
	 * named ({@code async-N}), and CallerRunsPolicy so overflow degrades to
	 * backpressure instead of dropped work or thread explosions.
	 * {@code @Async("autoIntegrateExecutor")} callers are unaffected (name
	 * qualifier). Property keys mirror Boot's canonical
	 * {@code spring.task.execution.pool.*} (documented in application.yaml).
	 *
	 * <p>Deliberately NOT named {@code taskExecutor}: the test classpath's
	 * {@code TestAsyncConfig} owns that bean name (a {@code @Primary}
	 * {@code SyncTaskExecutor} that makes test {@code @Async} synchronous).
	 * In test contexts the two primaries make the by-type lookup ambiguous
	 * and {@code @Async} falls back to the bean NAMED {@code taskExecutor}
	 * -- the test-sync executor -- so test semantics stay intact while prod
	 * resolves this bean as the single primary.
	 *
	 * <p>Shutdown (TPF-217 section 3.11, TPF-227). The executor is a
	 * {@link DrainingTaskExecutor}. It is not shut down at the context-close
	 * event: it accepts tasks until this bean is destroyed, so the hand-offs of
	 * requests that finish in the web server's graceful phase are run instead
	 * of silently discarded. Its running and queued tasks, and the tasks handed
	 * over meanwhile, are waited for in the executor's own lifecycle phase,
	 * after the web server, the scheduler and the other executors have stopped
	 * and before the Reactor Netty resources stop (phase 0) and the persistence
	 * beans are destroyed (this bean is created after them, so it is destroyed
	 * before them): everything the tasks use is still up during the wait.
	 * Nothing running is interrupted and nothing queued is cancelled.
	 * {@code awaitTermination}
	 * ({@code spring.task.execution.shutdown.await-termination-period}, env
	 * {@code ASYNC_POOL_SHUTDOWN_AWAIT}, 20 s) bounds that wait and the wait at
	 * destruction together, and is not cut by
	 * {@code spring.lifecycle.timeout-per-shutdown-phase}. At the bound one WARN
	 * line with the counts and the shutdown goes on; what is still running or
	 * queued then ends with the process. The bound shares the pod's grace
	 * period with the request drain: a kill at the end of the grace period ends
	 * the drain as well. A task submitted once the pool is shut down is
	 * discarded, as {@code CallerRunsPolicy} does, and logged at WARN.
	 */
	@Bean
	@Primary
	public ThreadPoolTaskExecutor defaultAsyncExecutor(
			@Value("${spring.task.execution.pool.core-size:4}") int coreSize,
			@Value("${spring.task.execution.pool.max-size:8}") int maxSize,
			@Value("${spring.task.execution.pool.queue-capacity:1000}") int queueCapacity,
			@Value("${spring.task.execution.shutdown.await-termination-period:20s}") Duration awaitTermination) {
		ThreadPoolTaskExecutor ex = new DrainingTaskExecutor(awaitTermination);
		ex.setCorePoolSize(coreSize);
		ex.setMaxPoolSize(maxSize);
		ex.setQueueCapacity(queueCapacity);
		ex.setThreadNamePrefix("async-");
		// CallerRunsPolicy plus a trace: overflow runs on the caller while the
		// pool is up; once it is shut down the task is discarded, as before,
		// but no longer without a word.
		ex.setRejectedExecutionHandler((Runnable task, ThreadPoolExecutor pool) -> {
			if (!pool.isShutdown()) {
				task.run();
			} else {
				log.warn("defaultAsyncExecutor is shut down: an @Async task was discarded");
			}
		});
		return ex;
	}

	/**
	 * Dedicated single-thread executor for {@link io.reliza.service.ReleaseFinalizerService}'s
	 * delayed finalize hops. NOT the {@code @Scheduled} pool (see
	 * {@link #taskScheduler(int)} -- this bean's existence is exactly why that
	 * one must be explicit). Named thread so it's attributable in dumps.
	 */
	@Bean
	public ScheduledExecutorService scheduledExecutorService() {
		return Executors.newSingleThreadScheduledExecutor(
				Thread.ofPlatform().name("release-finalizer").factory());
	}

	/**
	 * Dedicated, BOUNDED executor for after-commit product auto-integration.
	 * Caps background-integration concurrency so it can never exhaust the
	 * Hikari pool the way the old in-request, in-transaction path did
	 * (each integration briefly needs up to 2 connections — its own tx plus
	 * the REQUIRES_NEW version assignment). maxPoolSize small on purpose.
	 * Queue overflow just discards the immediate attempt; the durable
	 * flow_control marker + scheduler drain still guarantees the work runs.
	 */
	@Bean(name = "autoIntegrateExecutor")
	public org.springframework.core.task.TaskExecutor autoIntegrateExecutor() {
		org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor ex =
				new org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor();
		ex.setCorePoolSize(2);
		ex.setMaxPoolSize(3);
		ex.setQueueCapacity(2000);
		ex.setThreadNamePrefix("auto-integrate-");
		ex.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
		ex.initialize();
		return ex;
	}

	/**
	 * Dedicated, BOUNDED executor for the TEA act queue (task TEA-7): the automatic publishes and
	 * hides of the TEA_PUBLISH and TEA_HIDE output events, handed over after the trigger pass
	 * commits. Bounded because an act holds one pooled connection for seconds to minutes (two
	 * per step of a product's cascade) out of a pool of twenty, and may wait up to five minutes
	 * on another act's lease; TEA-5 round 3 recommends four. Discarding on overflow is safe: the
	 * request is durable on the release row and the per-minute drain runs it.
	 */
	@Bean(name = "teaActExecutor")
	public org.springframework.core.task.TaskExecutor teaActExecutor() {
		org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor ex =
				new org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor();
		ex.setCorePoolSize(2);
		ex.setMaxPoolSize(4);
		ex.setQueueCapacity(200);
		ex.setThreadNamePrefix("tea-act-");
		ex.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
		ex.initialize();
		return ex;
	}

	/**
	 * The package registry hash drain (FDAW-168 3.5): one thread, no queue, discarding on overflow, so a tick
	 * that hands over a drain while one runs is dropped and at most one drain runs per pod. Not the shared
	 * 3-thread scheduling pool: a slow registry never holds it.
	 */
	@Bean(name = "registryHashExecutor")
	public TaskExecutor registryHashExecutor() {
		ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
		ex.setCorePoolSize(1);
		ex.setMaxPoolSize(1);
		ex.setQueueCapacity(0);
		ex.setThreadNamePrefix("registry-hashes-");
		ex.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
		ex.initialize();
		return ex;
	}

	/**
	 * The draft Rebuild pool (task FDAW-30 3.5): one build at a time, a second only once fifty dispatches
	 * wait, since a build merges and runs three generators. Discarding on overflow is safe: the request is
	 * durable on the draft row and the per-minute drain dispatches it again.
	 */
	@Bean(name = "draftBuildExecutor")
	public TaskExecutor draftBuildExecutor() {
		ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
		ex.setCorePoolSize(1);
		ex.setMaxPoolSize(2);
		ex.setQueueCapacity(50);
		ex.setThreadNamePrefix("draft-build-");
		ex.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
		ex.initialize();
		return ex;
	}

}