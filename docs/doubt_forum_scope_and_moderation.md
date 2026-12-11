# Doubt forum — cross-school scope, filters and moderation

Date: 2026-12-10. Owner decisions: the forum is a genuine cross-school public
forum for authenticated users; teachers browse, answer and moderate but never
ask; frozen questions are retained for 3 days.

## Read model

`GET /doubt/questions` returns questions from every school. `schoolId` and
`gradeLevel` are **filters**, not access boundaries. Every question carries a
snapshot of the asker's school/grade at ask time (`school_id`, `grade_level`);
the snapshot is derived from `users.school_id`/`users.grade_level` and falls back
to the learner's active class when the user row is missing a value.

Query parameters:

| Param | Meaning |
| --- | --- |
| `subject` | Exact subject (case-insensitive) |
| `gradeLevel` | `Grade 8` and `8` both normalise to the same grade |
| `schoolId` | Filter to one school |
| `search` | Title/body/subject contains |
| `sort` | `recent` (default), `popular`, `unanswered` |
| `filter` | `bookmarked` (caller's bookmarks) or `frozen` (teacher/admin only) |

A frozen question is excluded from the public list for everyone except its
author and teachers/admins. The `frozen` filter is the moderator's review
queue.

## Write model

- `POST /doubt/questions` — learners only; a teacher/admin request is 403.
  `clientQuestionId` makes an ask replay idempotent per author.
- `POST /doubt/questions/{id}/answers` — learner/teacher; refused (409) while
  frozen and when the question is closed.
- `POST /doubt/questions/{id}/vote`, `POST /doubt/answers/{id}/vote` — toggles
  `up`/`down`; refused while frozen.
- `POST /doubt/questions/{id}/bookmark` — toggles the caller's bookmark; refused
  while frozen.
- `POST /doubt/answers/{id}/accept` — question author only; refused while frozen.
- `POST /doubt/questions/{id}/freeze` — teachers/admins; body
  `{ "frozen": true|false, "reason": "..." }`. A reason is required to freeze.
  Any teacher/admin may freeze any school's question (community moderation).

## Moderation and retention

- `doubt_moderation_events` records `FREEZE`, `UNFREEZE` and `DELETE_FROZEN`
  with the moderator, the moderator's school, the question title and the reason.
  The table has no FK to the question so the trail survives deletion.
- `DoubtFrozenRetentionScheduler` hard-deletes frozen questions after
  `DoubtService.FROZEN_RETENTION_DAYS` (3) days and writes `DELETE_FROZEN`.
- The web exposes Forum/Frozen tabs, a required-reason freeze dialog and the
  retention note. The platform console remains the only hard-delete surface.

## Tests

`src/test/kotlin/com/afrithecus/brainbox/api/doubt/DoubtWebTests.kt` covers:
cross-school read, school/grade filters, teacher ask 403, freeze reason
validation, frozen visibility/read-only behaviour, author/teacher visibility,
unfreeze, and retention deletion with an audit row.
