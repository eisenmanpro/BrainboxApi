package com.afrithecus.brainbox.api.security

import com.afrithecus.brainbox.api.common.config.HttpCachingConfig
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

/**
 * Stateless JWT security: /auth and actuator health are public; everything else
 * requires a valid bearer token. 401/403 responses use the standard envelope.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
class SecurityConfig(
    private val authTokenFilter: AuthTokenFilter,
    private val accountStateFilter: AccountStateFilter,
    private val envelopeWriter: SecurityEnvelopeWriter,
    private val rateLimitFilter: RateLimitFilter,
    private val idempotencyFilter: com.afrithecus.brainbox.api.common.idempotency.IdempotencyFilter,
    private val corsProperties: CorsProperties,
) {

    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        val entryPoint = RestAuthenticationEntryPoint(envelopeWriter)
        val accessDeniedHandler = RestAccessDeniedHandler(envelopeWriter)
        return http
            .csrf { it.disable() }
            .cors { it.configurationSource(corsConfigurationSource()) }
            .headers { headers ->
                headers.frameOptions { it.deny() }
                headers.referrerPolicy { it.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER) }
                // H1: drop Spring Security's default multi-directive Cache-Control so the writer
                // below is the single source of truth. The learner content reads set their own
                // private revalidation policy (ETag + max-age=60, must-revalidate, private) in
                // the controller; every other endpoint keeps a plain no-store. An unauthenticated
                // request never reaches a controller, so no endpoint policy can leak to an
                // anonymous caller.
                headers.cacheControl { it.disable() }
                headers.addHeaderWriter { request, response ->
                    response.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
                    val path = request.requestURI.removePrefix(request.contextPath)
                    if (!HttpCachingConfig.isContentReadPath(path)) {
                        response.setHeader("Cache-Control", "no-store")
                    }
                }
                headers.httpStrictTransportSecurity {
                    it.includeSubDomains(true).maxAgeInSeconds(31536000)
                }
            }
            .httpBasic { it.disable() }
            .formLogin { it.disable() }
            .logout { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { auth ->
                auth
                    .requestMatchers(
                        "/auth/login",
                        "/auth/login/phone",
                        "/auth/signup",
                        "/auth/signup/teacher",
                        // Signup directory: schools and their configured grades/classes (gaps.md 1C).
                        "/auth/signup/schools",
                        "/auth/signup/schools/**",
                        // Email verification and sign-in-email recovery (gaps.md 3/4).
                        "/auth/email/send-code",
                        "/auth/email/verify",
                        "/auth/recover-email",
                        "/auth/validate-ctc",
                        "/auth/forgot-password",
                        "/auth/verify-otp",
                        "/auth/reset-password",
                        "/auth/refresh",
                        // Public CBC project browse flow (landing page + guest id).
                        "/cbc/public/**",
                        "/actuator/health",
                        "/actuator/health/**",
                        "/actuator/info",
                        "/error",
                        // Signed report downloads: the client fetches fileUrl with no
                        // bearer header, so the HMAC-bound token is the authorization.
                        "/teacher/reports/download/**",
                        // IntaSend cannot present a bearer token; the callback is
                        // authenticated by the shared challenge inside PaymentService.
                        "/payments/mpesa/callback",
                        // WebSocket handshakes authenticate themselves in the
                        // LiveSignalingHandshakeInterceptor (Bearer token).
                        "/ws/**",
                        // SMS delivery reports: the provider cannot present a bearer token; the
                        // shared secret is checked with a constant-time comparison in the service.
                        "/webhooks/sms/**",
                    ).permitAll()
                    // Public reads: school directory, news feed/article, hosted media.
                    .requestMatchers(
                        org.springframework.http.HttpMethod.GET,
                        "/schools/**",
                        "/news/**",
                        "/landing/**",
                        "/media/**",
                        // About + FAQ are fetched by both clients before any session exists.
                        "/about/**",
                        // The app downloads the adaptive-difficulty model at startup,
                        // before a session exists; the manifest carries the SHA-256.
                        "/models/**",
                    ).permitAll()
                    .anyRequest().authenticated()
            }
            .exceptionHandling {
                it.authenticationEntryPoint(entryPoint)
                it.accessDeniedHandler(accessDeniedHandler)
            }
            .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter::class.java)
            .addFilterBefore(idempotencyFilter, UsernamePasswordAuthenticationFilter::class.java)
            .addFilterBefore(authTokenFilter, UsernamePasswordAuthenticationFilter::class.java)
            // Server-side account-state gate: a pending/unverified account authenticates but gets 403
            // on every data route (gaps.md item 1D).
            .addFilterAfter(accountStateFilter, AuthTokenFilter::class.java)
            .build()
    }

    @Bean
    fun corsConfigurationSource(): CorsConfigurationSource {
        val source = UrlBasedCorsConfigurationSource()
        if (corsProperties.allowedOrigins.isNotEmpty()) {
            val configuration = CorsConfiguration().apply {
                allowedOrigins = corsProperties.allowedOrigins
                allowedMethods = listOf(
                    HttpMethod.GET.name(),
                    HttpMethod.POST.name(),
                    HttpMethod.PUT.name(),
                    HttpMethod.PATCH.name(),
                    HttpMethod.DELETE.name(),
                    HttpMethod.OPTIONS.name(),
                )
                allowedHeaders = listOf(
                    "Authorization",
                    "Content-Type",
                    "Accept",
                    "X-Device-Id",
                    "X-Brainbox-Flavor",
                    "X-Brainbox-Role",
                    "X-Brainbox-SubRole",
                    "X-Brainbox-School",
                    "X-Idempotency-Key",
                )
                exposedHeaders = listOf("Content-Disposition", "Retry-After")
                allowCredentials = false
                maxAge = 3600
            }
            source.registerCorsConfiguration("/**", configuration)
        }
        return source
    }

    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder()
}
