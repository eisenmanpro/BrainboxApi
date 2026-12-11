# Auth hardening: account surface, role changes, proxying and CORS

Status: implemented.

## 1. Account surface vs data routes

`AccountStateFilter` no longer treats all of `/auth/**` as an account surface. A pending or
unverified account may reach only:

```text
login / signup / email verification / recovery / refresh / me / logout / change-password
```

Data-equivalent routes stay closed:

```text
/auth/teachers/**     approval, freeze, transfer, profile decisions
/auth/students/**     learner approval queue
/auth/rotate-ctc      code mutation
/auth/ctc/**          freeze/unfreeze
```

A pending first ICT admin can read its own state but cannot approve itself or anyone else.

## 2. Role changes are read from the database

`AuthTokenFilter` resolves the current `users` row for every authenticated request and builds the
principal from the **current** role/sub-role, not the claims in the access token. An admin
promotion or demotion therefore takes effect on the next request instead of waiting for the 24h
access-token TTL. The session-id revocation check remains.

## 3. Production secrets fail fast

`application-prod.yml` and `application-staging.yml` require `JWT_SECRET` and
`REPORT_DOWNLOAD_SECRET` with no default. A deployment that forgets either cannot start; it can
never sign tokens with the public development key from `application.yml`.

## 4. Client IP rate limiting

`app.security.rate-limit.trust-forwarded-for` defaults to `false`; the filter uses
`request.remoteAddr`. Set it to `true` only behind a proxy that **overwrites**
`X-Forwarded-For`. Otherwise an attacker can spoof a new IP per request and bypass the bucket.

## 5. CORS

`app.security.cors.allowed-origins` (`CORS_ALLOWED_ORIGINS`, comma-separated) is the browser
allow-list. Development defaults to the local web ports; production/staging default to empty so
an operator must name the real web origin. Allowed methods are GET/POST/PUT/PATCH/DELETE/OPTIONS;
the web's custom headers and `Content-Disposition`/`Retry-After` are exposed.

## 6. Class Teacher Code lifecycle

`TeacherCodeService` is the single source of truth:

- only a verified `CTEACHER`/`GRADE_COORDINATOR` who owns an active class can hold a
  student-usable code;
- a normal teacher or ICT admin has no code;
- promotion/class assignment issues a fresh code, demotion/release/removal deactivates it;
- assigning or moving a class updates every learner's `joinedTeacherId` and
  `referredByTeacherCode` to the new owner's code;
- a class with learners cannot be released, deleted, transferred or left by a removed teacher
  until a replacement is assigned.

`V78__retire_non_class_teacher_codes.sql` retires codes that the old signup model issued to
normal teachers and admins.
