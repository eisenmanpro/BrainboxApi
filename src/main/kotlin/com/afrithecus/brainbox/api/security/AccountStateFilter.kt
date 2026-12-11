package com.afrithecus.brainbox.api.security

import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Server-side enforcement of the account state machine (gaps.md item 1D). An account may hold a
 * session while its email is unconfirmed or an ICT admin has not approved it, but it must not reach
 * any data: the client's waiting screen is a courtesy, not the gate. Without this filter a pending
 * teacher could call the API directly and read the school's roster.
 *
 * The account surface is deliberately narrower than "/auth/...": login, verification, recovery,
 * refresh, me and logout stay reachable, while decision endpoints (`/auth/teachers/...`,
 * `/auth/students/...`) and CTC rotation are data-route-equivalent and stay closed until approval.
 * A pending first ICT admin therefore cannot approve themselves or anyone else.
 *
 * A school-generated PIN (`mustChangeCredential`) opens only `/auth/me`, `/auth/change-password`,
 * `/auth/refresh` and `/auth/logout`; the learner must choose a new PIN before any data route.
 */
@Component
class AccountStateFilter(
    private val userRepository: UserRepository,
    private val envelopeWriter: SecurityEnvelopeWriter,
) : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val uri = request.requestURI
        // Public reads and webhooks are not account data; a bearer is irrelevant here.
        if (isPublic(uri)) {
            filterChain.doFilter(request, response)
            return
        }
        val principal = SecurityContextHolder.getContext().authentication?.principal as? CurrentUser
        if (principal == null) {
            filterChain.doFilter(request, response)
            return
        }
        val user = userRepository.findById(principal.userId).orElse(null)
        if (user == null) {
            envelopeWriter.writeUnauthorized(request, response)
            return
        }
        if (!user.isActive) {
            envelopeWriter.writeRestricted(
                request, response, ApiErrorCode.ACCOUNT_INACTIVE,
                "This account is not active. Contact your school's admin.",
            )
            return
        }
        if (user.emailVerificationRequired && user.emailVerifiedAt == null && !isPendingAllowed(uri)) {
            envelopeWriter.writeRestricted(
                request, response, ApiErrorCode.EMAIL_NOT_VERIFIED,
                "Verify your email address to continue.",
            )
            return
        }
        // The staff approval gate (gaps.md item 1D). Learner approvals remain the class
        // teacher's workflow; this gate is about teacher accounts that self-signup.
        if (user.role == Role.TEACHER && user.verificationStatus != AccountStatus.VERIFIED &&
            !isPendingAllowed(uri)
        ) {
            envelopeWriter.writeRestricted(
                request, response, ApiErrorCode.ACCOUNT_PENDING,
                "Your account is waiting for approval. You will get access once it is approved.",
            )
            return
        }
        // A temporary PIN from the school must be replaced before any data access. The
        // change-password route itself stays open, otherwise the account could never recover.
        if (user.mustChangeCredential && !isPublic(uri) && !isCredentialChangeAllowed(uri)) {
            envelopeWriter.writeRestricted(
                request, response, ApiErrorCode.CREDENTIAL_CHANGE_REQUIRED,
                "Set a new PIN before continuing.",
            )
            return
        }
        filterChain.doFilter(request, response)
    }

    private fun isPublic(uri: String): Boolean = PUBLIC.any { uri == it || uri.startsWith(it) }

    private fun isPendingAllowed(uri: String): Boolean =
        ACCOUNT_SURFACE.any { uri == it || uri.startsWith(it) }

    private fun isCredentialChangeAllowed(uri: String): Boolean =
        CREDENTIAL_CHANGE_SURFACE.any { uri == it || uri.startsWith(it) }

    private companion object {
        /** Unauthenticated public reads and provider callbacks. */
        val PUBLIC = listOf(
            "/actuator",
            "/error",
            "/ws/",
            "/schools/",
            "/news/",
            "/landing/",
            "/media/",
            "/about/",
            "/models/",
            "/cbc/public/",
            "/webhooks/",
            "/teacher/reports/download/",
            "/payments/mpesa/callback",
        )

        /**
         * The account surface a pending/unverified account may still reach so it can sign in,
         * confirm its address, recover a credential, refresh, read its own state and sign out.
         * Decision endpoints and CTC mutations are intentionally absent.
         */
        val ACCOUNT_SURFACE = listOf(
            "/auth/login",
            "/auth/signup",
            "/auth/email/",
            "/auth/recover-email",
            "/auth/forgot-password",
            "/auth/verify-otp",
            "/auth/reset-password",
            "/auth/refresh",
            "/auth/me",
            "/auth/logout",
            "/auth/change-password",
            "/auth/phone/verification",
        )

        /** A temporary PIN may only read its own state or replace itself. */
        val CREDENTIAL_CHANGE_SURFACE = listOf(
            "/auth/me",
            "/auth/change-password",
            "/auth/refresh",
            "/auth/logout",
        )
    }
}
