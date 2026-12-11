# Email verification, the signup directory and the account-state gate

Status: implemented (gaps.md items 1–4). This document is the contract the web and Android
clients and the API all implement.

## 1. Staff signup contract — `POST /auth/signup/teacher`

```json
{
  "name": "Jane Wanjiku",
  "phoneNumber": "0712345678",
  "password": "at-least-8-chars",
  "email": "jane@example.com",
  "schoolId": "<uuid from /auth/signup/schools>",
  "subRole": "TEACHER | ICT_ADMIN",
  "grades": ["Grade 4"],
  "subjects": ["Mathematics"],
  "tscNumber": "TSC-1",
  "stayLoggedIn": true
}
```

Rules enforced **server-side** (the client may not relax them):

- `email` is required, normalised to lower-case and must be unique (case-insensitive).
- `schoolId` is required and must be an active school from the public directory. A teacher
  can never create a school by typing a name.
- Public signup has exactly **two** roles. Class teacher and coordinator are admin assignments,
  not public choices: a new teacher always starts normal.
  - `ICT_ADMIN` (the "ICT Admin / HOI" card): no grades and no class. The first admin of a
    school may self-signup and stays `PENDING_VERIFICATION` until the platform console approves
    it. A later ICT admin may also self-signup and stays pending until an approved ICT admin (or
    the platform) approves it. A pending admin can read its own state but cannot approve anyone,
    including itself.
  - `TEACHER`: one or more grades from the catalogue, no class. The school must already have at
    least one **VERIFIED** ICT admin; otherwise signup is **403** with the “contact your school
    admin” message. This prevents a teacher from being stranded at a school with nobody who can
    approve them.
- A school with no configured classes cannot accept class-teacher assignments; its ICT admin
  configures the catalogue first (`PUT /admin/schools/{id}/config`, `classes[]`).
- If the school's `registrationOpen` is false the request is **403** with the school name in
  the message; the client shows that message.
- `studentCount` is not part of the contract: it is neither asked for nor returned.
- The response has `success`, `user`, `emailVerificationRequired: true` and `maskedEmail` — and
  **`sessionToken: null`**. `ctc`/`ctcShareText` are null for normal teachers and ICT admins:
  a student-usable Class Teacher Code is issued when an admin assigns an owned class.
- `POST /auth/validate-ctc` refuses a code whose teacher is not `VERIFIED`, is not a
  `CTEACHER`/`GRADE_COORDINATOR`, or does not own exactly one active class. The same predicate
  governs learner signup.

## 2. Signup directory — public reads

- `GET /auth/signup/schools` → `[{id, name, registrationOpen}]`
- `GET /auth/signup/schools/{schoolId}` → `{id, name, registrationOpen, hasApprovedIctAdmin, grades[], classes[{name, gradeLevel}]}`

Only names and ids are published. No learner counts, staff counts or learner data.

## 3. Email verification

- `POST /auth/email/send-code {identifier}` — neutral for known/unknown addresses, throttled.
- `POST /auth/email/verify {identifier, code}` → `AuthResponse` **with** a session token.
- 6-digit code, hashed at rest, single use, 10-minute TTL, 5 attempts, 60 s resend cool-down,
  5 requests/hour/account.
- `POST /auth/login` with a correct password but an unconfirmed address answers **403**
  `EMAIL_NOT_VERIFIED`, with `details.email` / `details.maskedEmail`, so the client can
  move to the code step.
- Transport: one `TransactionalEmailSender` seam. Production selects `MAIL_PROVIDER=mailjet`
  (SMTP through `in-v3.mailjet.com`); the development default is the logging sink. The code is
  never returned by any endpoint.

### Configuration

| Environment | Meaning |
|---|---|
| `MAIL_PROVIDER` | `mailjet` (production) or `logging` (development sink) |
| `MAIL_FROM` | verified Mailjet sender address (sending fails loudly if unset) |
| `MAIL_FROM_NAME` | display name on the message |
| `MJ_APIKEY_PUBLIC` / `MJ_APIKEY_PRIVATE` | Mailjet SMTP username/password |
| `EMAIL_VERIFICATION_ENABLED` | default `true`; `false` disables the gate only for new signups |
| `EMAIL_VERIFICATION_CODE_TTL` etc. | code lifecycle overrides |
| `MAIL_LOG_BODY` | development only: print the message body (contains the code) |

Password-reset codes use the same transport: `POST /auth/forgot-password` emails the account
address when a real transport is configured.

## 4. "Which email did I sign up with?"

- `POST /auth/recover-email {identifier}` (phone number or email) →
  `{found, maskedEmail}`. Only the masked address is disclosed (e.g. `j***@example.com`).
- `POST /auth/verify-otp` also returns `maskedEmail` once the reset code is verified.
- Both are per-identifier throttled and sit behind the platform IP rate limit. The masking
  trade-off (it does reveal that an account exists) is deliberate: the product needs a
  recovery path, and the returned value cannot be used to sign in.

## 5. Account-state gate (server-enforced)

`AccountStateFilter` runs after bearer authentication and refuses, with a machine-readable
403, every data route for:

- `ACCOUNT_INACTIVE` — deactivated / rejected / frozen accounts;
- `EMAIL_NOT_VERIFIED` — accounts that still owe the email code;
- `ACCOUNT_PENDING` — **staff** accounts awaiting ICT-admin approval (`user.role=TEACHER`).

The account-surface routes stay reachable: login, signup, email verification, recovery, refresh,
`me`, logout and change-password. Data-equivalent `/auth` routes — `teachers/**`, `students/**`,
`rotate-ctc` and `ctc/**` — are closed for a pending account. This is what stops a pending first
ICT admin from approving itself or reading the learner queue. Public reads and provider webhooks
stay reachable. The client's waiting screen is a courtesy; a pending teacher cannot read school
data by calling the API directly.

## 6. Verification

- Server: targeted auth suites plus the full suite (see the change log in the commit).
- The Mailjet SMTP channel was verified live against the owner account before this shipped.
