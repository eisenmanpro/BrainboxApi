package com.afrithecus.brainbox.api.common.error

import org.springframework.http.HttpStatus

/**
 * Machine-readable error codes paired with the HTTP status they map to.
 * The serialized "error" value is the enum name (e.g. INVALID_ARGUMENT).
 */
enum class ApiErrorCode(val httpStatus: HttpStatus) {
    INVALID_ARGUMENT(HttpStatus.BAD_REQUEST),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED),
    /**
     * No account exists for the supplied identifier. Login-only: the client shows a
     * "check the email or phone number" hint instead of a generic failure. Throttling
     * still applies to every miss, so this is not a free enumeration oracle.
     */
    ACCOUNT_NOT_FOUND(HttpStatus.UNAUTHORIZED),
    /** The account exists but the password/PIN is wrong. Login-only, same throttle. */
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
    FORBIDDEN(HttpStatus.FORBIDDEN),
    /** Correct credentials, but the account's email address has not been confirmed yet. */
    EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN),
    /** Authenticated, but an ICT admin has not approved the account: it has no data access. */
    ACCOUNT_PENDING(HttpStatus.FORBIDDEN),
    /** The account was deactivated (rejected, frozen or deleted). */
    ACCOUNT_INACTIVE(HttpStatus.FORBIDDEN),
    /** A school-generated temporary PIN must be changed before the account can use data. */
    CREDENTIAL_CHANGE_REQUIRED(HttpStatus.FORBIDDEN),
    NOT_FOUND(HttpStatus.NOT_FOUND),
    CONFLICT(HttpStatus.CONFLICT),
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
}
