package com.afrithecus.brainbox.api.auth

import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.mail.TransactionalEmailSender
import com.afrithecus.brainbox.api.sms.SmsGateway
import com.afrithecus.brainbox.api.sms.SmsGatewayFactory
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

/**
 * Out-of-band delivery of a password/PIN reset code. The API response never carries the OTP.
 *
 * Email is preferred when the account has one and the transactional transport is configured.
 * Learners have no email, so the same code can be delivered by SMS once an operator enables
 * `app.auth.password-reset.sms-enabled` and the HostPinnacle credentials. The provider is
 * deliberately a single gateway, not a fallback chain: replaying an OTP through a second
 * provider would send two valid codes and confuses the user. A delivery failure is swallowed
 * on purpose so the forgot-password response stays neutral.
 */
interface PasswordResetNotifier {
    fun send(user: UserEntity, otp: String)
}

@Component
class ConfiguredPasswordResetNotifier(
    private val sender: TransactionalEmailSender,
    private val properties: PasswordResetProperties,
    private val phoneProperties: PhoneVerificationProperties,
    private val mapper: ObjectMapper,
) : PasswordResetNotifier {

    override fun send(user: UserEntity, otp: String) {
        val credentialLabel = if (user.credentialKind == CredentialRules.KIND_PIN) "PIN" else "password"
        val email = user.email?.takeIf { it.isNotBlank() }
        if (email != null && sender.configured) {
            val body = buildString {
                append("Hi ").append(user.name.trim().ifEmpty { "there" }).append(",\n\n")
                append("Your BrainBox ").append(credentialLabel).append(" reset code is ").append(otp).append(".\n")
                append("It expires in 10 minutes. Do not share it.\n\n")
                append("If you did not ask to reset your ").append(credentialLabel).append(", ignore this email.\n\n")
                append("BrainBox")
            }
            runCatching { sender.send(email, "Your BrainBox " + credentialLabel + " reset code", body) }
                .onFailure { log.warn("Password reset email delivery failed for user {}: {}", user.id, it.message) }
            return
        }

        if (properties.smsEnabled) {
            val phone = PhoneNumbers.normalize(user.phoneNumber.orEmpty())
            if (phone != null) {
                val message = "Your BrainBox " + credentialLabel + " reset code is " + otp +
                    ". It expires in 10 minutes. Do not share it."
                runCatching { smsGateway.send(phone, message) }
                    .onFailure { log.warn("Password reset SMS delivery failed for user {}: {}", user.id, it.message) }
                return
            }
        }

        if (properties.logOtp) {
            log.warn("Password reset code for user {}: {}", user.id, otp)
        } else {
            log.info("Password reset code generated for user {} (no usable delivery channel configured)", user.id)
        }
    }

    /** One provider, matching the phone-verification credentials; built only when SMS is enabled. */
    private val smsGateway: SmsGateway by lazy {
        val provider = properties.smsProvider.ifBlank { phoneProperties.provider }
        SmsGatewayFactory.forProvider(provider, phoneProperties, mapper)
    }

    private companion object {
        val log = LoggerFactory.getLogger(ConfiguredPasswordResetNotifier::class.java)
    }
}
