# Learner credentials: PIN, forced change and school-side reset

Status: implemented (API + web roster). Android consumes this contract; the learner app has
no separate web surface.

## 1. Signup

A learner signs up at `POST /auth/signup` with name, phone number, their class teacher code
(CTC) and a **4-digit PIN**. The PIN is the server credential (`credentialKind = "PIN"`); it is
not a device pattern/biometric. Phone/device unlock is deliberately not part of this contract.
This endpoint creates learner accounts only; staff use `/auth/signup/teacher`.

The class teacher code must belong to a **verified class teacher/coordinator who owns an
active class**. A normal teacher's code cannot create a learner.

Production requires the code: `app.auth.student-signup.require-ctc` defaults to `true`
(`STUDENT_SIGNUP_REQUIRE_CTC`). The code is the only source of school/grade/class; any
client-supplied school is ignored. Signup creates the learner's class-membership row.
The flag exists only for a deliberate legacy migration window and for older test fixtures.

## 2. School-side reset (teacher / ICT admin)

Endpoints:

```text
POST /teacher/classes/{classId}/students/{studentId}/reset-pin
POST /admin/schools/{schoolId}/learners/{studentId}/reset-pin
```

Who may call:

- the platform ADMIN or the school's ICT_ADMIN (school-scoped);
- a grade coordinator for a learner in their grade;
- the class owner of a class the learner belongs to.

Only `accountKind = FULL` learners can be reset. Roster-only learners have no credential;
use `Enable app access` first.

Response (returned exactly once, never logged):

```json
{
  "studentId": "…",
  "name": "Learner Name",
  "temporaryPin": "7351",
  "mustChange": true
}
```

Effects:

- the server generates a non-trivial 4-digit PIN;
- `users.password_hash` is replaced and `credential_kind = PIN`;
- `users.must_change_credential = true`;
- every active session/refresh token for the learner is revoked;
- an audit-log row and an in-app notification are written.

The web roster shows the PIN once with a **Copy PIN** button. The PIN must never be placed
in a toast, log, analytics event or URL.

## 3. Forced change at next sign-in

`/auth/login` and `/auth/me` return `mustChangeCredential: true`. The account may authenticate,
but `AccountStateFilter` answers every data route with:

```json
{ "error": "CREDENTIAL_CHANGE_REQUIRED", "message": "Set a new PIN before continuing." }
```

Only these account routes stay open while the flag is set:

```text
GET  /auth/me
POST /auth/change-password
POST /auth/refresh
POST /auth/logout
```

`POST /auth/change-password` checks the temporary PIN as `currentPassword`, enforces the
4-digit learner PIN shape, clears the flag and revokes the learner's other sessions. Android
should route a learner with `mustChangeCredential` straight to the change-PIN screen and not
show the dashboard until it is cleared.

## 4. Forgot PIN

The OTP lifecycle is shared with staff password reset: 6 digits, hashed at rest, 10-minute
TTL, single-use, attempt-capped, throttled.

Delivery is channel-aware:

- email when the account has one and the mail transport is configured;
- SMS when `PASSWORD_RESET_SMS_ENABLED=true` and the account has a phone.

SMS uses the same HostPinnacle/Africa's Talking/Beem credentials as phone verification. The
provider is a single gateway, not a fallback chain: an OTP must never be sent twice.

Configuration:

```yaml
app.auth.password-reset:
  log-otp: ${AUTH_LOG_OTP:false}
  sms-enabled: ${PASSWORD_RESET_SMS_ENABLED:false}
  sms-provider: ${PASSWORD_RESET_SMS_PROVIDER:}   # blank inherits phone-verification provider
```

`POST /auth/verify-otp` returns `maskedEmail` and `maskedPhone` so the client can say where
the code went. `POST /auth/reset-password` enforces the stored credential kind: a learner
must set a 4-digit PIN, a teacher 8+ characters, and the forced-change flag is cleared
because the learner chose the credential themselves.

Until SMS is enabled, a learner who forgot the PIN asks their class teacher or ICT admin to
reset it from the roster. That path works without SMS.

## 5. Android compliance notes

- Signup: collect a 4-digit PIN; do not offer a device pattern/biometric as the account
  credential.
- Login: show the change-PIN screen when `mustChangeCredential` is true; do not allow
  navigation to learner screens first.
- Forgot PIN: label the new credential as a 4-digit PIN, not a password.
- Roster reset is a teacher/admin action; the learner app only receives the notification and
  the forced-change gate.
