package com.afrithecus.brainbox.api.auth

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Password/PIN reset delivery. Email remains the default; SMS is dormant until an operator
 * enables it and provides the same HostPinnacle credentials used by phone verification.
 * The OTP lifecycle is unchanged and lives in [PasswordResetService].
 */
@ConfigurationProperties(prefix = "app.auth.password-reset")
data class PasswordResetProperties(
    /** Development only: log the generated code when no transport is configured. */
    val logOtp: Boolean = false,
    /** Enables SMS delivery for accounts without a usable email (learners). */
    val smsEnabled: Boolean = false,
    /** Blank inherits app.auth.phone-verification.provider, so one credential block serves both. */
    val smsProvider: String = "",
)
