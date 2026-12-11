package com.afrithecus.brainbox.api.security

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Browser origins allowed to call the API directly. The web frontend and API are different
 * origins in dev and production, so without an explicit list every browser call fails.
 * Native apps do not use CORS. Set CORS_ALLOWED_ORIGINS as a comma-separated list per environment.
 */
@ConfigurationProperties(prefix = "app.security.cors")
data class CorsProperties(
    val allowedOrigins: List<String> = emptyList(),
)
