package com.afrithecus.brainbox.api.auth

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.auth.web.ChangePasswordRequest
import com.afrithecus.brainbox.api.auth.web.LoginRequest
import com.afrithecus.brainbox.api.auth.web.RefreshRequest
import com.afrithecus.brainbox.api.auth.web.RefreshResponse
import com.afrithecus.brainbox.api.auth.web.SignupRequest
import com.afrithecus.brainbox.api.auth.web.SubscriptionPayload
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.TeacherRoleInvariant
import com.afrithecus.brainbox.api.identity.entity.RefreshTokenEntity
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.entity.UserSessionEntity
import com.afrithecus.brainbox.api.identity.model.AccountKind
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SessionRole
import com.afrithecus.brainbox.api.identity.model.SubscriptionStatus
import com.afrithecus.brainbox.api.identity.model.SubscriptionTier
import com.afrithecus.brainbox.api.identity.repository.RefreshTokenRepository
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolRegistrationRequestEntity
import com.afrithecus.brainbox.api.identity.repository.SchoolRegistrationRequestRepository
import com.afrithecus.brainbox.api.identity.repository.SchoolSystemSettingsRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.identity.repository.UserSessionRepository
import com.afrithecus.brainbox.api.identity.web.UserPayloadFactory
import com.afrithecus.brainbox.api.notification.WebCounterpartNoticeService
import com.afrithecus.brainbox.api.security.AuthThrottle
import com.afrithecus.brainbox.api.security.JwtTokenService
import com.afrithecus.brainbox.api.security.TokenHash
import com.afrithecus.brainbox.api.subscription.Entitlements
import com.afrithecus.brainbox.api.subscription.SubscriptionService
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Clock
import java.util.UUID

/**
 * Authentication flows (doc 01 §1): signup, login, refresh rotation with reuse
 * detection, logout, and /auth/me. Multi-session policy (doc 01 §5): at most 3
 * student sessions per device, single session per device for teachers/parents.
 */
@Service
class AuthService(
    private val userRepository: UserRepository,
    private val schoolRepository: SchoolRepository,
    private val sessionRepository: UserSessionRepository,
    private val refreshRepository: RefreshTokenRepository,
    private val enrollment: com.afrithecus.brainbox.api.identity.LearnerEnrollmentService,
    private val studentSignup: StudentSignupProperties,
    private val subscriptionService: SubscriptionService,
    private val settingsRepository: SchoolSystemSettingsRepository,
    private val schoolRegistrationRequests: SchoolRegistrationRequestRepository,
    private val passwordEncoder: PasswordEncoder,
    private val jwtTokenService: JwtTokenService,
    private val userPayloadFactory: UserPayloadFactory,
    private val authThrottle: AuthThrottle,
    private val webCounterpart: WebCounterpartNoticeService,
    private val adminSignInPolicy: com.afrithecus.brainbox.api.identity.AdminSignInPolicyService,
    private val teacherRoleInvariant: TeacherRoleInvariant,
    private val clock: Clock,
) {

    // ------------------------------------------------------------------ auth

    @Transactional
    fun signup(request: SignupRequest, deviceId: String?): AuthResponse {
        val role = parseSignupRole(request.role)
        // F9/N6: one canonical phone format, and a learner's credential is a 4-digit PIN
        // when the client names that kind (legacy learner passwords keep working).
        val phone = PhoneNumbers.normalize(request.phoneNumber)
            ?: throw invalidArgument("phoneNumber is not a valid Kenyan phone number")
        val credentialKind = CredentialRules.kindOr(request.credentialKind, role)
        CredentialRules.validate(credentialKind, request.password)?.let { throw invalidArgument(it) }

        if (userRepository.existsByPhoneNumber(phone)) {
            throw conflict("An account with this phone number already exists")
        }

        val inspection = if (role == Role.STUDENT) {
            if (request.teacherCode.isNullOrBlank()) {
                if (studentSignup.requireCtc) {
                    throw invalidArgument("Enter your Class Teacher Code. Your school, grade and class come from that code.")
                }
                null
            } else {
                val result = enrollment.inspect(request.teacherCode)
                if (!result.isValid) throw invalidArgument(result.message)
                result
            }
        } else {
            null
        }

        // A valid CTC is authoritative: its teacher's school/class wins over any client field.
        val school = inspection?.teacher?.schoolId
            ?.let { schoolRepository.findById(it).orElse(null) }
            ?: resolveSchool(
                requestedId = request.schoolId?.takeIf { it.isNotBlank() },
                requestedName = request.schoolName?.takeIf { it.isNotBlank() },
                teacherSchoolId = null,
            )
        if (inspection != null && school != null && !school.isActive) {
            throw invalidArgument("That school is not accepting sign-ups.")
        }
        if (school != null && settingsRepository.findById(school.id).orElse(null)?.registrationOpen == false) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Registration is currently closed for this school")
        }
        val resolvedSchoolId = school?.id

        val user = UserEntity().apply {
            this.phoneNumber = phone
            name = request.name.trim()
            passwordHash = passwordEncoder.encode(request.password)
                ?: throw IllegalStateException("Password encoding failed")
            this.role = role
            this.credentialKind = credentialKind
            this.schoolId = resolvedSchoolId
            studentAdmissionNumber = if (role == Role.STUDENT) generateAdmissionNumber() else null
            this.joinedTeacherId = inspection?.teacher?.id
            referredByTeacherCode = inspection?.code?.code
            this.gradeLevel = inspection?.clazz?.gradeLevel
            isActive = true
            // F9/N6: no role signs up already verified. Learners and teachers both follow
            // the school's approval pattern; there is no PARENT signup path any more.
            isVerified = false
            verificationStatus = AccountStatus.PENDING_VERIFICATION
        }
        userRepository.save(user)
        if (inspection != null) enrollment.enroll(user, inspection)

        subscriptionService.ensure(user.id)
        return issueAuthResponse(user, deviceId, includeTokens = true, message = "Account created")
    }

    @Transactional
    fun login(request: LoginRequest, deviceId: String?): AuthResponse {
        val identifier = request.identifier.trim()
        authThrottle.check(LOGIN_THROTTLE_PREFIX + identifier)
        // Login errors are distinguishable because the UI has to tell the user what to fix
        // ("no such account" vs "wrong password"). Every failure still records a throttle
        // hit, so a wrong identifier is no cheaper than a wrong password.
        val user = resolveByIdentifier(identifier) ?: run {
            authThrottle.recordFailure(LOGIN_THROTTLE_PREFIX + identifier)
            throw ApiException(
                ApiErrorCode.ACCOUNT_NOT_FOUND,
                "No account matches those details. Check the email address or phone number and try again.",
            )
        }

        // A roster-only learner record has no credentials by design; it must never
        // yield a session even if someone knows its admission number.
        if (user.accountKind != AccountKind.FULL) failLogin(identifier)
        // A rejected/frozen account is a real state the user cannot fix by retyping a
        // password; the 403 names it without disclosing credentials or other accounts.
        if (!user.isActive) {
            authThrottle.recordFailure(LOGIN_THROTTLE_PREFIX + identifier)
            throw ApiException(
                ApiErrorCode.ACCOUNT_INACTIVE,
                "This account is not active. Contact your school admin to restore access.",
            )
        }
        if (!passwordEncoder.matches(request.password, user.passwordHash)) failLogin(identifier)

        // A signup account has no access until the emailed code is confirmed (gaps.md item 3).
        // The password already matched, so naming the masked address is not an enumeration oracle.
        if (user.emailVerificationRequired && user.emailVerifiedAt == null) {
            throw ApiException(
                ApiErrorCode.EMAIL_NOT_VERIFIED,
                "Verify your email address before signing in.",
                // The password matched, so naming the address is not an enumeration oracle; the
                // client needs the real address to complete the code step, and shows it masked.
                mapOf(
                    "email" to (user.email ?: ""),
                    "maskedEmail" to (user.email?.let { Emails.mask(it) } ?: ""),
                ),
            )
        }

        // N4: a school may restrict administrator sign-in. The owner is exempt, and the
        // refusal happens AFTER the password check so it is not an account-enumeration oracle.
        adminSignInPolicy.enforceAllowed(user)
        // A stale CTEACHER row with no owned class must never obtain class-teacher claims.
        teacherRoleInvariant.normalize(user)
        authThrottle.clear(LOGIN_THROTTLE_PREFIX + identifier)
        user.lastLogin = clock.instant()
        userRepository.save(user)
        // One-time announcement that the same workspace exists on the web (item 6). An
        // announcement must never be the reason a login fails.
        runCatching { webCounterpart.ensureNotified(user) }
        return issueAuthResponse(user, deviceId, includeTokens = true, message = "Login successful")
    }

    /** A wrong credential on a real account: friendly copy, throttled like every failure. */
    private fun failLogin(identifier: String): Nothing {
        authThrottle.recordFailure(LOGIN_THROTTLE_PREFIX + identifier)
        throw ApiException(
            ApiErrorCode.INVALID_CREDENTIALS,
            "That password is not correct. Check it and try again.",
        )
    }

    @Transactional
    fun refresh(request: RefreshRequest): RefreshResponse {
        val now = clock.instant()
        val stored = refreshRepository.findByTokenHash(TokenHash.sha256Hex(request.refreshToken))
            ?: throw unauthorized("Invalid refresh token")

        if (stored.revoked) {
            // Rotation family reuse = possible token theft: revoke the whole family.
            val family = refreshRepository.findByFamilyOrderByCreatedAtDesc(stored.family)
            val newerActive = family.any { !it.revoked && it.createdAt.isAfter(stored.createdAt) }
            if (newerActive) {
                family.forEach { it.revoked = true }
                refreshRepository.saveAll(family)
                sessionRepository.findAllByUserIdAndIsActiveTrue(stored.userId).forEach {
                    it.isActive = false
                    sessionRepository.save(it)
                }
            }
            throw unauthorized("Invalid refresh token")
        }
        if (!stored.expiresAt.isAfter(now)) {
            stored.revoked = true
            refreshRepository.save(stored)
            throw unauthorized("Invalid refresh token")
        }

        val user = userRepository.findById(stored.userId).orElse(null)
            ?: throw unauthorized("Invalid refresh token")
        if (!user.isActive) {
            throw unauthorized("Invalid refresh token")
        }
        // N4: defence in depth for a token minted between the switch write and its revoke.
        adminSignInPolicy.enforceAllowed(user)
        teacherRoleInvariant.normalize(user)
        stored.sessionId?.let { sessionId ->
            val session = sessionRepository.findByIdAndIsActiveTrue(sessionId)
            if (session == null) {
                stored.revoked = true
                refreshRepository.save(stored)
                throw unauthorized("Invalid refresh token")
            }
        }

        // Rotate: revoke presented token, issue a new one in the same family.
        stored.revoked = true
        refreshRepository.save(stored)
        val newToken = jwtTokenService.newRefreshToken()
        refreshRepository.save(
            RefreshTokenEntity().apply {
                userId = stored.userId
                sessionId = stored.sessionId
                tokenHash = newToken.hash
                family = stored.family
                expiresAt = now.plus(jwtTokenService.refreshTtl())
            }
        )

        val accessToken = jwtTokenService.issueAccessToken(
            userId = user.id,
            role = user.role,
            subRole = user.subRole,
            sessionId = stored.sessionId,
        )
        return RefreshResponse(
            accessToken = accessToken,
            refreshToken = newToken.raw,
            expiresIn = jwtTokenService.accessTtlSeconds(),
        )
    }

    @Transactional
    fun logout(currentUser: CurrentUser) {
        val tokens = currentUser.sessionId?.let { refreshRepository.findAllBySessionIdAndRevokedFalse(it) }
            ?: refreshRepository.findAllByUserIdAndRevokedFalse(currentUser.userId)
        tokens.forEach { it.revoked = true }
        refreshRepository.saveAll(tokens)

        currentUser.sessionId?.let { sessionId ->
            sessionRepository.findByIdAndIsActiveTrue(sessionId)?.let {
                it.isActive = false
                sessionRepository.save(it)
            }
        }
    }

    /**
     * Role/account switching (doc 01 §5.3): a parent may switch into a linked
     * child's session on the same device. Tokens are issued for the child.
     */
    @Transactional
    fun switchSession(
        currentUser: CurrentUser,
        request: com.afrithecus.brainbox.api.auth.web.SwitchSessionRequest,
        deviceId: String?,
    ): AuthResponse {
        if (currentUser.role != Role.PARENT) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only parents can switch to a child session")
        }
        val childId = runCatching { UUID.fromString(request.targetUserId) }.getOrNull()
            ?: throw invalidArgument("targetUserId is not a valid identifier")
        val child = userRepository.findById(childId).orElse(null)
            ?: throw notFound("Child account not found")
        if (child.role != Role.STUDENT) throw invalidArgument("targetRole must match a STUDENT account")
        if (child.accountKind != AccountKind.FULL) throw notFound("Child account not found")

        val linked = userRepository.findByParentUserId(currentUser.userId)
        if (linked.none { it.id == child.id }) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Child is not linked to this parent")
        }
        if (request.targetRole.trim().uppercase() != Role.STUDENT.name) {
            throw invalidArgument("targetRole does not match the target account")
        }
        return issueAuthResponse(child, deviceId, includeTokens = true, message = "Session switched")
    }

    @Transactional
    fun me(currentUser: CurrentUser): AuthResponse {
        val user = userRepository.findById(currentUser.userId).orElse(null)
            ?: throw ApiException(ApiErrorCode.UNAUTHORIZED, "Account no longer exists")
        return issueAuthResponse(user, currentUser.deviceId, includeTokens = false, message = "OK")
    }

    /** Token-free account view used by the approval/lifecycle responses. */
    @Transactional(readOnly = true)
    fun accountResponse(user: UserEntity, message: String): AuthResponse =
        issueAuthResponse(user, null, includeTokens = false, message = message)

    /**
     * Self-service password change. Validation failures return an AuthResponse
     * with success=false (HTTP 200) to match the client's response handling;
     * success revokes every other session/refresh token for the account.
     */
    @Transactional
    fun changePassword(currentUser: CurrentUser, request: ChangePasswordRequest): AuthResponse {
        val user = userRepository.findById(currentUser.userId).orElse(null)
            ?: throw ApiException(ApiErrorCode.UNAUTHORIZED, "Account no longer exists")
        if (request.currentPassword.isBlank()) return failure(user, "Current password is required.")
        // F9/N6: enforce the account's stored credential kind (PIN = 4 digits, PASSWORD = 8+).
        CredentialRules.validate(user.credentialKind, request.newPassword)?.let { return failure(user, it) }
        if (!passwordEncoder.matches(request.currentPassword, user.passwordHash)) {
            return failure(user, "Current password is incorrect.")
        }
        if (passwordEncoder.matches(request.newPassword, user.passwordHash)) {
            return failure(user, "New password must differ from the current one.")
        }
        user.passwordHash = passwordEncoder.encode(request.newPassword)
            ?: throw IllegalStateException("Password encoding failed")
        // A temporary school-issued PIN stops being temporary once the learner chooses
        // their own credential; the data-route gate lifts on the next request.
        user.mustChangeCredential = false
        userRepository.save(user)
        revokeOtherSessions(currentUser, user.id)
        return accountResponse(user, "Password changed successfully.")
    }

    private fun failure(user: UserEntity, message: String): AuthResponse =
        accountResponse(user, message).copy(success = false)

    /** A password change signs every other device out, keeping the caller's session. */
    /** Signs out a user everywhere (approval freeze/reject, password change). */
    @Transactional
    fun revokeAllUserSessions(userId: UUID) {
        refreshRepository.findAllByUserIdAndRevokedFalse(userId).forEach { it.revoked = true }
        sessionRepository.findAllByUserIdAndIsActiveTrue(userId).forEach { it.isActive = false }
    }

    private fun revokeOtherSessions(currentUser: CurrentUser, userId: UUID) {
        val keep = currentUser.sessionId
        val tokens = refreshRepository.findAllByUserIdAndRevokedFalse(userId)
            .filter { keep == null || it.sessionId != keep }
        if (tokens.isNotEmpty()) {
            tokens.forEach { it.revoked = true }
            refreshRepository.saveAll(tokens)
        }
        val sessions = sessionRepository.findAllByUserIdAndIsActiveTrue(userId)
            .filter { keep == null || it.id != keep }
        if (sessions.isNotEmpty()) {
            sessions.forEach { it.isActive = false }
            sessionRepository.saveAll(sessions)
        }
    }

    // ------------------------------------------------------------- internals

    /** Builds the login-shaped response and (optionally) registers a session. */
    fun issueAuthResponse(
        user: UserEntity,
        deviceId: String?,
        includeTokens: Boolean,
        message: String,
    ): AuthResponse {
        val sessionId = if (includeTokens) registerSession(user, deviceId) else null
        val subscriptionView = subscriptionService.view(user.id)

        val linkedChildren = if (user.role == Role.PARENT) {
            userRepository.findByParentUserId(user.id).map { userPayloadFactory.toPayload(it) }
        } else {
            null
        }

        val accessLevel = Entitlements.accessLevel(
            role = user.role,
            subscriptionStatus = SubscriptionStatus.valueOf(subscriptionView.status),
            subscriptionTier = SubscriptionTier.valueOf(subscriptionView.tier),
            isVerified = user.isVerified,
        )

        var sessionToken: String? = null
        var refreshToken: String? = null
        if (includeTokens) {
            sessionToken = jwtTokenService.issueAccessToken(
                userId = user.id,
                role = user.role,
                subRole = user.subRole,
                sessionId = sessionId,
                deviceId = cleanDeviceId(deviceId),
            )
            val generated = jwtTokenService.newRefreshToken()
            refreshRepository.save(
                RefreshTokenEntity().apply {
                    userId = user.id
                    this.sessionId = sessionId
                    tokenHash = generated.hash
                    family = UUID.randomUUID()
                    expiresAt = clock.instant().plus(jwtTokenService.refreshTtl())
                }
            )
            refreshToken = generated.raw
        }

        return AuthResponse(
            success = true,
            message = message,
            sessionToken = sessionToken,
            refreshToken = refreshToken,
            user = userPayloadFactory.toPayload(user),
            subscription = SubscriptionPayload(
                userId = user.id.toString(),
                status = subscriptionView.status,
                tier = subscriptionView.tier,
                expiryDate = subscriptionView.expiryDate,
                amountPaid = subscriptionView.totalPaid,
                mpesaTransactionId = subscriptionView.mpesaTransactionId,
            ),
            accessLevel = accessLevel.name,
            linkedChildren = linkedChildren,
        )
    }

    /**
     * Device session policy (doc 01 §5.1). ADMIN has no device-session row; the
     * users.user_sessions.role CHECK only permits STUDENT/TEACHER/PARENT.
     */
    private fun registerSession(user: UserEntity, deviceId: String?): UUID? {
        if (user.role == Role.ADMIN) return null
        val role = SessionRole.valueOf(user.role.name)
        val device = cleanDeviceId(deviceId)
        val now = clock.instant()

        sessionRepository.findTopByUserIdAndDeviceIdAndIsActiveTrueOrderByLastActiveAtDesc(user.id, device)
            ?.let { existing ->
                existing.role = role
                existing.lastActiveAt = now
                sessionRepository.save(existing)
                return existing.id
            }

        val cap = if (role == SessionRole.STUDENT) STUDENT_SESSION_CAP else 1
        val active = sessionRepository.findAllByUserIdAndIsActiveTrueOrderByLastActiveAtAscIdAsc(user.id)
        if (active.size >= cap) {
            val evictCount = active.size - (cap - 1)
            active.take(evictCount).forEach {
                it.isActive = false
                sessionRepository.save(it)
            }
        }

        val session = UserSessionEntity().apply {
            this.userId = user.id
            this.deviceId = device
            this.role = role
            lastActiveAt = now
            createdAt = now
        }
        sessionRepository.save(session)
        return session.id
    }

    private fun resolveByIdentifier(identifier: String): UserEntity? {
        if (identifier.isBlank()) return null
        // Legacy rows may hold a different formatting of the same number; try both.
        val phone = userRepository.findByPhoneNumber(identifier)
            ?: PhoneNumbers.normalize(identifier)?.let { userRepository.findByPhoneNumber(it) }
        if (phone != null) return phone
        if (identifier.contains('@')) {
            return userRepository.findByEmail(identifier.lowercase())
        }
        return userRepository.findByStudentAdmissionNumber(identifier)
    }

    private fun parseSignupRole(value: String): Role {
        val role = runCatching { Role.valueOf(value.trim().uppercase()) }.getOrNull()
        // This public endpoint creates learner accounts only. Staff have their own flow with
        // email verification and the school's approved-admin gate; a TEACHER row created here
        // would bypass both. PARENT/ADMIN are refused for the same one-account reason.
        if (role != Role.STUDENT) {
            throw invalidArgument("Staff accounts must use /auth/signup/teacher. This endpoint creates learner accounts only.")
        }
        return role
    }

    private fun resolveSchool(
        requestedId: String?,
        requestedName: String?,
        teacherSchoolId: UUID?,
    ): SchoolEntity? {
        if (requestedId != null) {
            val id = runCatching { UUID.fromString(requestedId) }.getOrNull()
                ?: throw invalidArgument("schoolId is not a valid identifier")
            return schoolRepository.findById(id).orElseThrow { notFound("School not found") }
        }
        if (requestedName != null) {
            // Signup accepts a school by name, which is how a learner joins their own school. A
            // name that matches nothing creates one — so match forgivingly first, or "Alpha
            // School", "alpha  school" and "ALPHA SCHOOL" quietly become three public schools.
            val name = normalizeName(requestedName)
            findExistingSchool(name)?.let { return it }
            val created = schoolRepository.save(
                SchoolEntity().apply {
                    this.name = name
                    // Not created from the console, so it must await review: an inactive school is
                    // hidden from every public read (directory, search, trending, detail) until an
                    // approval activates it.
                    isActive = false
                }
            )
            queueForReview(created)
            return created
        }
        return teacherSchoolId?.let { id -> schoolRepository.findById(id).orElse(null) }
    }

    /**
     * Case- and whitespace-insensitive lookup so signup cannot mint a duplicate school from a
     * variant of a name that already exists. Only an exact match after normalisation reuses a
     * row: a genuinely different name still creates its own school, which is the intended
     * "my school is not listed" behaviour.
     */
    private fun findExistingSchool(normalizedName: String): SchoolEntity? {
        schoolRepository.findByNameIgnoreCase(normalizedName)?.let { return it }
        val probe = normalizedName.substringBefore(' ').takeIf { it.length >= 3 } ?: return null
        return schoolRepository.findByNameContainingIgnoreCaseOrderByNameAsc(probe)
            .firstOrNull { normalizeName(it.name).equals(normalizedName, ignoreCase = true) }
    }

    private fun normalizeName(raw: String): String = raw.trim().replace(WHITESPACE, " ")

    /**
     * A school minted at signup becomes publicly visible immediately, so it must also land in the
     * console's review queue — otherwise a public school exists that nobody ever approved.
     * Approval is idempotent (it finds the school by name and activates it), so this is safe even
     * though the school already exists. submittedBy is null: signup is not an authenticated
     * submission yet.
     */
    private fun queueForReview(school: SchoolEntity) {
        if (schoolRegistrationRequests.findBySchoolNameIgnoreCaseAndStatus(school.name, "PENDING") != null) return
        schoolRegistrationRequests.save(
            SchoolRegistrationRequestEntity().apply {
                requestId = UUID.randomUUID().toString()
                schoolName = school.name
                submittedBy = null
                status = "PENDING"
            }
        )
    }

    private fun generateAdmissionNumber(): String {
        val epoch = clock.millis() / 1000
        repeat(MAX_ADMISSION_ATTEMPTS) {
            val candidate = "BB-" + epoch + "-" + "%04d".format(random.nextInt(10000))
            if (userRepository.findByStudentAdmissionNumber(candidate) == null) return candidate
        }
        throw ApiException(ApiErrorCode.CONFLICT, "Could not allocate an admission number, retry")
    }

    private fun cleanDeviceId(deviceId: String?): String =
        deviceId?.trim()?.take(128)?.takeIf { it.isNotEmpty() } ?: "unknown-device"

    private fun unauthorized(message: String) = ApiException(ApiErrorCode.UNAUTHORIZED, message)

    private companion object {
        const val STUDENT_SESSION_CAP = 3
        const val MAX_ADMISSION_ATTEMPTS = 20
        val WHITESPACE = Regex("\\s+")
        const val LOGIN_THROTTLE_PREFIX = "login:"
        val random = SecureRandom()
    }
}
