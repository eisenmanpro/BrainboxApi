# Teacher Role, Class and Subject Lifecycle

Status: implemented (API + web), 2026-11-28. Product rules supplied 2026-11-27.

## 0. Implementation status

Implemented in the API repo:

- `V42__teacher_role_class_lifecycle.sql` and `V43__teacher_assignment_reminders.sql`: nullable
  class ownership, `teacher_class_subjects`, `teacher_assignment_state` (with reminder de-dup
  columns), `teacher_role_events`.
- `TeacherAccessPolicy`: ownership vs subject-teaching read model and subject-aware authoring check.
- `PUT /admin/schools/{schoolId}/teachers/{teacherId}/role`: NORMAL → CTEACHER →
  GRADE_COORDINATOR and the reverse, including coordinator replacement, class release, 7-day
  clock, audit, notification and capture-lock guard.
- Admin + teacher teaching-assignment CRUD (`/admin/schools/{id}/teachers/{id}/teaching-assignments`,
  `/teacher/my-classes`, `/teacher/teaching-assignments`).
- Frozen Teachers list + ICT-admin-only unfreeze; daily freeze job with 3-day and 1-day reminders.
- Homework and teacher exam authoring wired to `TeacherAccessPolicy`.
- `RoleChangeTransferService`: class and grade chat groups plus house groups follow the new owner;
  messages and delivered notifications stay with the account.
- Tests: `TeacherRoleLifecycleTests` (9), `TeacherAssignmentTests` (6), `TeacherFreezeTests` (4),
  `RoleChangeTransferTests` (3).

Implemented in the web repo: Admin → Users & Teachers role modal, Classes-taught editor and Frozen
Teachers tab; teacher My Classes screen with add/edit/remove subject classes and grace banner.

## 1. The rule in one sentence

A teacher has **one role class they own** (only if CTeacher/coordinator) and **any number of
classes they teach subjects in**; the school ICT admin assigns the role class and the classes a
normal teacher teaches, the teacher chooses the subjects, and a teacher with neither an owned
class nor a subject assignment is frozen after 7 days.

## 2. Canonical model

Two different relationships, never conflated:

| Relationship | Meaning | Who sets it | Cardinality |
|---|---|---|---|
| **Ownership** (`class teacher`) | The teacher is the class teacher of this class. It defines the CTeacher/coordinator role and gives full-class authoring rights. | ICT admin only | 0 or 1 per teacher |
| **Teaching assignment** (`subject teacher`) | The teacher teaches one or more named subjects in this class. Does not make them the class teacher. | ICT admin (baseline) or the teacher themselves for non-role classes | 0..n per teacher |

A **grade coordinator** is a CTeacher with grade-wide duties: they must own a class in the grade
they coordinate and there is exactly one coordinator per grade per school.

### Role capabilities

| Role | Owned class | Teaching assignments | Grade-wide authority |
|---|---|---|---|
| NORMAL (`subRole = null`) | none | 0..n | none |
| CTEACHER | exactly 1 | 0..n | none |
| GRADE_COORDINATOR | exactly 1, in the coordinated grade | 0..n | one grade |
| ICT_ADMIN | none | none | whole school admin |

### Authoring rights

- Owner of a class: may author homework, quizzes and platform exams for **all subjects** in that
  class, and may issue to the class as a whole.
- Subject teacher in a class: may author only for the **subjects assigned to them** in that class.
- Never author for a class where they are neither owner nor subject teacher.
- Paper-exam **mark capture** keeps its existing rule: a class teacher cannot capture their own
  class; they capture another class in the grade for that exam session. Ownership does not change
  that rule.

## 3. Lifecycle

| Action | Role before → after | Owned class | Teaching assignments | Credentials |
|---|---|---|---|---|
| Assign a class to a normal teacher | NORMAL → CTEACHER | class assigned by ICT admin | kept; teacher may remove extra ones | unchanged |
| Promote a CTeacher to coordinator | CTEACHER → GRADE_COORDINATOR | kept; must be in the coordinated grade | kept | unchanged |
| Replace a coordinator | old GRADE_COORDINATOR → CTEACHER; new → GRADE_COORDINATOR | old keeps their class; new must own a class in the grade | both kept | unchanged |
| Demote a coordinator | GRADE_COORDINATOR → CTEACHER | **kept** (they remain class teacher) | kept | unchanged |
| Further demote a CTeacher | CTEACHER → NORMAL | **released** (class becomes unassigned) | kept; if none, grace period starts | unchanged |
| Demote a coordinator directly to normal | GRADE_COORDINATOR → NORMAL | released | kept; if none, grace period starts | unchanged |

Hard rules:

1. **Credentials are never touched.** A role change updates the same `users` row. It must not
   create a new account, copy an email/phone/password, or point the login at another user.
2. A CTeacher cannot exist without an owned class. If the class is released, the account must
   become NORMAL (or be assigned another class in the same operation).
3. A coordinator cannot exist without an owned class in the coordinated grade.
4. Demotion is two explicit steps if the ICT admin wants NORMAL: coordinator → CTeacher (keeps
   class), then CTeacher → NORMAL (releases class). The UI must show both actions separately.
5. A demotion must be blocked while the teacher has an active, non-finalized paper-exam capture
   lock. The admin is told to finalize/release the exam first.
6. Releasing a class never deletes historical homework, exams, marks or reports. It only removes
   future authoring access.

## 4. Current implementation gaps

- `teacher_classes.teacher_user_id` is the only class relationship; there is no
  class+subject teaching table.
- `teacher_settings.subjects_taught` / `grades_taught` are global text lists, not per class.
- The only role mutation endpoint is the coordinator assignment
  (`PUT /admin/schools/{id}/grades/{grade}/coordinator`). There is no CTeacher → NORMAL action.
- Class and subject changes are gated behind teacher change requests
  (`TeacherSettingsService.updateProfile`, `TeacherChangeRequestService`). That conflicts with
  "teacher chooses subjects" and "teacher can CRUD classes they teach".
- `teacher_classes` has no unique constraint preventing one teacher owning several classes.
- Freezing is manual (`AccountStatus.FROZEN`); there is no class-configuration deadline job.
- Managed-teacher payloads do not expose owned class, teaching classes, coordinator grade, grace
  deadline or frozen state.

## 5. Data model

### 5.1 New table: teaching assignments

```sql
create table teacher_class_subjects (
    id              uuid primary key,
    school_id       uuid not null references schools(id),
    teacher_id      uuid not null references users(id) on delete cascade,
    class_id        uuid not null references teacher_classes(id) on delete cascade,
    subject_code    varchar(64) not null,
    assigned_by     uuid null references users(id),
    source          varchar(16) not null check (source in ('ICT_ADMIN','TEACHER')),
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now(),
    version         bigint not null default 0
);

-- one row per teacher/class/subject; removal deletes the row (history stays in audit logs)
create unique index uq_tcs_teacher_class_subject
    on teacher_class_subjects (teacher_id, class_id, subject_code);

-- one teacher per subject in a class (decision D1)
create unique index uq_tcs_class_subject
    on teacher_class_subjects (class_id, subject_code);

create index ix_tcs_teacher on teacher_class_subjects (teacher_id);
```

H2, used by the test profile, does not support partial/filtered indexes. The one-owned-class and
one-coordinator-per-grade rules are therefore enforced by the service under the school-row lock,
with service tests; a PostgreSQL partial index can be added later as defence in depth.

`subject_code` uses the same code as the grade subject configuration (`eng`, `mat`, ...).
Owner classes do **not** create rows for every subject; ownership is implicit all-subject access.
Rows are only for classes the teacher does not own.

### 5.2 Assignment state (grace / freeze)

```sql
create table teacher_assignment_state (
    teacher_id             uuid primary key references users(id) on delete cascade,
    class_deadline_at      timestamptz null,
    frozen_for_no_class    boolean not null default false,
    frozen_at              timestamptz null,
    frozen_reason          varchar(255) null,
    reactivation_count     integer not null default 0,
    last_role_change_at    timestamptz null,
    last_role_changed_by   uuid null references users(id),
    updated_at             timestamptz not null default now()
);
```

### 5.3 Role history

```sql
create table teacher_role_events (
    id                 uuid primary key,
    school_id          uuid not null references schools(id),
    teacher_id         uuid not null references users(id) on delete cascade,
    actor_id           uuid null references users(id),
    from_role          varchar(32) not null,
    to_role            varchar(32) not null,
    from_owned_class   uuid null references teacher_classes(id),
    to_owned_class     uuid null references teacher_classes(id),
    coordinator_grade  varchar(32) null,
    reason             varchar(500) null,
    created_at         timestamptz not null default now()
);
```

### 5.4 Constraints

The service enforces, under a school-row lock:

- one owned class per teacher (`teacher_classes.teacher_user_id` — now nullable, so a demotion can
  release a class to the unassigned pool);
- one coordinator per grade per school;
- one teacher per class+subject (also a database unique index).

The H2 test profile cannot express PostgreSQL partial indexes. A PostgreSQL partial unique index
can be added later as defence in depth, after cleaning any existing duplicates.

### 5.5 Existing fields

- `teacher_classes.teacher_user_id` stays the source of truth for class ownership.
- `teacher_settings.subjects_taught` and `grades_taught` become **derived/display** values.
  They must no longer be written directly by `/teacher/settings` or `/teacher/profile`.
- `users.sub_role` and `users.grade_level` stay the source of truth for role/coordinator grade.

## 6. Access policy service

Add `TeacherAccessPolicy` (identity/classes module) and use it everywhere a teacher/class/subject
decision is made:

```text
ownedClass(teacher) -> TeacherClass?
teachingAssignments(teacher) -> List<ClassSubject>
classesForTeacher(teacher) -> ownedClass + teachingAssignments.class (distinct)
subjectsFor(teacher, class) -> owner ? all configured subjects : assigned subject codes
canAuthor(teacher, class, subject) -> owner || active assignment for (class, subject)
```

Consumers to migrate (at minimum):

- `homework/TeacherHomeworkService`
- `exams/TeacherExamService`, `exams/TeacherExamAnalysisService`
- `live/TeacherLiveClassService`
- `attendance/AttendanceService`
- `timetable/TimetableService`
- `teacher/TeacherDashboardService`, `TeacherSettingsService`
- `traditional/TraditionalExamService` for read access (capture rules stay separate)

Every list that currently uses "classes owned by teacher" for authoring must switch to
`classesForTeacher`. Paper-exam capture stays on its existing class-lock logic.

## 7. API surface

### Admin (ICT_ADMIN, school-scoped; ADMIN platform)

Extend `GET /admin/schools/{schoolId}/managed-teachers` payload with:

```json
{
  "role": "CTEACHER",
  "ownedClass": { "id": "...", "name": "Blue", "gradeLevel": "Grade 4" },
  "coordinatorGrade": null,
  "teachingAssignments": [
    { "classId": "...", "className": "Coral", "subjects": ["eng", "mat"] }
  ],
  "classDeadlineAt": null,
  "frozenForNoClass": false
}
```

New/changed endpoints:

- `GET /admin/schools/{schoolId}/teachers/frozen` — the Frozen Teachers tab. Returns only
  `frozen_for_no_class` accounts with:
  ```json
  {
    "teacherId": "...", "name": "Faith Wambui", "email": "teacher4@lakeview.test",
    "roleBeforeFreeze": "NORMAL", "frozenAt": "...", "frozenReason": "No class configured",
    "ownedClass": null, "teachingAssignments": [],
    "lastClassDeadlineAt": "...", "reactivationCount": 1
  }
  ```
- `POST /admin/schools/{schoolId}/teachers/{teacherId}/unfreeze` — **ICT admin of that school
  only**; body `{ "reason": "..." }`. Clears `frozen_for_no_class`, restores
  `verificationStatus = VERIFIED` and `isActive = true`, resets the class deadline to
  `now + 7 days` if the teacher still has no owned class and no teaching assignment, then audits
  and notifies. This is the only path that removes a freeze.
- `PUT /admin/schools/{schoolId}/teachers/{teacherId}/role`
  ```json
  { "role": "NORMAL" | "CTEACHER" | "GRADE_COORDINATOR",
    "ownedClassId": "uuid|null",
    "gradeLevel": "Grade 4|null",
    "reason": "..." }
  ```
  One transaction: validate, release/assign ownership, demote current coordinator if replacing,
  write `teacher_role_events`, audit, notify. Returns the updated teacher.
- `GET /admin/schools/{schoolId}/teachers/{teacherId}/assignments`
- `POST /admin/schools/{schoolId}/teachers/{teacherId}/teaching-assignments`
  ```json
  { "classId": "...", "subjectCodes": ["eng"] }
  ```
- `PUT /admin/schools/{schoolId}/teachers/{teacherId}/teaching-assignments/{assignmentId}`
- `DELETE /admin/schools/{schoolId}/teachers/{teacherId}/teaching-assignments/{assignmentId}`
- Existing `PUT /admin/schools/{schoolId}/classes/{classId}/teacher` stays the class reassignment
  primitive; the role endpoint calls the same service.

### Teacher (self-service)

- `GET /teacher/classes` — owned class (read-only) + teaching classes with subjects, plus
  `classDeadlineAt`, `frozenForNoClass`, `role`.
- `POST /teacher/teaching-assignments` `{classId, subjectCodes}` — add a non-role class they teach.
- `PUT /teacher/teaching-assignments/{id}` — change subjects.
- `DELETE /teacher/teaching-assignments/{id}` — remove a non-role class.
- `GET /teacher/classes/{classId}/subjects` — available subject codes for the grade.
- Class **ownership** changes remain admin-only; a teacher change request is still the path to
  ask for a different owned class, but not to change subjects.
- Teaching-assignment changes are direct (no approval), source = `TEACHER`.
- Admin-created assignments have source = `ICT_ADMIN`; the teacher may still remove them
  (product rule: they may remove extra classes from their dashboard), but the UI warns that
  removing the last class starts the 7-day clock.

### Conflict responses

- Subject already taught by another teacher in the class: `409` naming the teacher and subject.
- Class is the caller's owned class: `409` "You already own this class; extra subjects are not
  needed."
- Class not in the caller's school/grade: `403/404`.
- Remove last class while NORMAL: allowed, starts grace period and returns deadline.

## 8. UI

### Admin teacher detail

- **Frozen Teachers tab** lives in **Admin → Users & Teachers** (`admin-users`), beside
  *Pending Teachers* and *Managed*. Tab label: `Frozen Teachers (n)`.
  - Lists only accounts frozen by the no-class rule, not manually frozen accounts.
  - Each row: name, email/phone, last role, frozen date, reason, last class deadline,
    owned class (usually none), teaching-class count, reactivation count.
  - Actions: **Assign class** (opens the class picker and role/teaching-assignment dialog),
    **Unfreeze** (requires a reason; this is the only way to remove the freeze), **View profile**.
  - Empty state: "No teachers are frozen for missing class assignments."
  - The tab is visible to the school ICT admin only; it is not shown to coordinators or
    teachers. Unfreeze is never available from the teacher's own screens.
  - Unfreezing without assigning a class starts a fresh 7-day grace period and shows that
    deadline in the row, so the account does not immediately re-freeze.
- Role card: current role, owned class, coordinator grade.
- Primary action changes with role:
  - NORMAL: **Make class teacher** (class picker) / **Make coordinator** (grade + class).
  - CTEACHER: **Make coordinator** / **Demote to normal teacher**.
  - GRADE_COORDINATOR: **Remove coordinator role** (→ CTEACHER, keeps class) /
    **Demote to normal teacher** (releases class, with confirmation).
- Every destructive demotion shows what happens to the class and whether a grace period starts.
- Teaching assignments table: class, subjects, source, assigned by; add/edit/remove.
- Status column: Active / Grace (deadline date) / Frozen for no class.
- Reassigning a class that already has an owner requires confirmation and names the current
  owner.

### Teacher "My Classes"

- **My class** card: owned class, read-only, "Assigned by school"; shows learners count.
- **Classes I teach** card: each class with subject chips, add/remove buttons; no class ownership
  controls.
- Empty state for NORMAL: "You do not have a class yet. Choose at least one class you teach
  within 7 days or your account will be frozen." with an **Add class** action.
- Subject picker sourced from the grade's configured subjects.
- Banner with days remaining while in grace.
- On role change, a one-time banner explaining the new role and class outcome.

### Coordinator dashboard

Already added welcome card with class name; extend it to show `Class Coral · 2 teaching classes`
if desired (not required by this plan).

## 9. Notifications

Use `NotificationService.notifyUser` (in-app) plus push/SMS per teacher preferences.

| Trigger | Recipient | Message |
|---|---|---|
| Role changed | teacher | "Your role changed from X to Y. Your class Blue was kept/released. [Open My Classes]" |
| Class assigned/reassigned | new + previous owner | "You are now class teacher of Blue." / "Blue was reassigned; you are now a normal teacher." |
| Demoted to NORMAL with no assignments | teacher | "You no longer have a class. Choose at least one class you teach within 7 days to avoid being frozen." |
| Grace reminder | teacher | 3 days and 1 day before deadline, same CTA. |
| Frozen | teacher + ICT admin | Teacher: "Your account was frozen because no class was configured. Your ICT admin can restore it." Admin: "Faith Wambui was frozen for no class assignment. Open Frozen Teachers." |
| Assignment added | teacher | "You now teach English in Coral. Choose your subjects if not set." |
| Unfrozen | teacher | "Your account is active again. [deadline if no class]" |

Notifications must be idempotent (one reminder per milestone) and carry a deep link to My Classes.
Audit every role/class/assignment change with actor, before/after values.

### 9.1 Messages, notifications and groups when a role changes

Ownership of an account's history never moves to another account: direct messages, sent copies,
delivered notifications and parent-message threads stay with the user id, so a demotion or promotion
cannot expose one teacher's private inbox to another. What does move is the **space** attached to a
class or a grade, because the incoming teacher must be able to moderate it:

| Object | On class owner change | On coordinator change | On demotion to NORMAL |
|---|---|---|---|
| Class chat group (`class_groups.class_id`) | `teacher_id`/`teacher_name` move to the new class owner; if the class is unowned, to the school ICT admin | unchanged | group stays with the class, not the teacher |
| Grade chat group (`scope=GRADE`) | unchanged | moves to the new coordinator | unchanged |
| System school groups | never transferred | never transferred | never transferred |
| Group members | old owner removed unless ICT admin; new owner added as `TEACHER` member | same | old owner removed where they were only a moderator |
| Group messages/polls | unchanged, same `group_id`, full history visible to the new moderator | unchanged | unchanged |
| House groups (`teacher_house_groups.class_id`) | `teacher_id` moves with the class owner | unchanged | stays with the class |
| Direct messages (`messages`) | never re-addressed; sender/recipient ids are account history | same | same |
| Notifications (`notifications`) | never re-addressed; the new owner gets a fresh "you now manage…" notification | same | role-update notification only |

Implementation: `RoleChangeTransferService` is called by `TeacherRoleService` after ownership or
coordinator changes. It writes no message rows and deletes none; it only reassigns group ownership
and membership, then notifies the incoming and outgoing owner with deep links to Class Groups.

## 10. Freeze job

Scheduled Spring job (hourly or daily) over `teacher_assignment_state`:

```text
for each active TEACHER with class_deadline_at <= now:
    if owns an active class OR has an active teaching assignment with >=1 subject:
        clear deadline, frozen_for_no_class = false
    else:
        verification_status = FROZEN
        is_active = false
        frozen_for_no_class = true
        audit + notify teacher and ICT admin
```

Start/reset the deadline when:

- a teacher account is approved or created with no class and no assignments;
- a CTeacher is demoted to NORMAL and has no teaching assignments;
- the last teaching assignment is removed while NORMAL;
- a class is released without assigning another class.

Do not start it for a CTeacher/coordinator who owns a class. If their class is released, they are
demoted to NORMAL first, then the clock starts.

Freeze is a hard block (existing `AccountStatus.FROZEN` behavior: `isActive = false`). The teacher
had the full 7 days and reminders. After freezing, **only the school ICT admin can remove it**, from
the **Frozen Teachers** tab on Admin → Users & Teachers: either assign a class/teaching assignment
or use **Unfreeze** with a reason. An unfreeze with no class starts a fresh 7-day deadline; it does
not leave the account permanently exempt. The scheduler must never unfreeze on its own, and no
teacher-facing screen exposes an unfreeze action.

## 11. Migration and rollout

1. **Schema**: add `teacher_class_subjects`, `teacher_assignment_state`, `teacher_role_events`;
   add the two partial unique indexes after cleaning duplicates.
2. **Backfill**: keep existing `teacher_classes.teacher_user_id` ownership. Do not invent
   per-class subjects from the old global `subjects_taught`; mark those teachers as needing
   configuration. Owners implicitly keep all subjects in their class.
3. **Policy**: add `TeacherAccessPolicy` and switch read-only consumers first (dashboard, class
   lists), then authoring services.
4. **Admin API/UI**: role endpoint + teacher detail editor + class assignment; keep existing
   coordinator endpoint as a wrapper over the new role service.
5. **Teacher API/UI**: My Classes, subject pickers, add/remove teaching classes, grace banner.
6. **Notifications and freeze**: role change, assignment changes, reminders, the Frozen Teachers
   tab on Admin → Users & Teachers, and the ICT-admin-only unfreeze action.
7. **Seed/demo data**: Lakeview reset to the agreed mapping (Joseph → Blue CTeacher; Samuel →
   Coral coordinator; Faith normal; Catherine normal/no class) and test grace/freeze with a
   disposable account.

Rollback: new tables/columns are additive; switch consumers back to the old lookups if needed.
Do not drop `teacher_settings` fields until a later release.

## 12. Acceptance tests

1. Coordinator demotion keeps the owned class, becomes CTEACHER, same login email/phone/user id,
   and receives a role-change notification.
2. Further demotion CTEACHER → NORMAL releases the class, keeps teaching assignments, and starts
   the 7-day clock when no assignments remain.
3. Normal → CTeacher requires an owned class; the teacher keeps existing teaching classes and can
   remove them.
4. Normal teacher gets classes from the ICT admin, chooses subjects; cannot change ownership.
5. Teacher can add/remove a non-role class and its subjects; cannot touch the owned class.
6. Subject conflict: another teacher already teaches English in Coral → 409 naming the holder.
7. A teacher cannot capture their own class in paper-exam mark entry, and the class selector omits
   it; classes bound to another teacher for that exam are omitted.
8. Owner can author homework/exams for all subjects in their class; subject teacher only for
   assigned subjects; neither can author for an unassigned class.
9. Normal teacher with no class and no assignment is reminded at day 3/1 and frozen at day 7;
   assigning a class before day 7 prevents the freeze; admin assignment after freeze reactivates.
10. Frozen Teachers tab on Admin → Users & Teachers lists only no-class freezes, shows the
    frozen date/reason, and offers Assign class / Unfreeze. A coordinator or teacher cannot see
    or call the unfreeze endpoint; an ICT admin of another school gets 403.
11. Unfreezing without a class starts a fresh 7-day deadline; the next scheduler run does not
    immediately re-freeze. Unfreezing with a class assignment clears the deadline.
12. Two coordinators for one grade are rejected (HTTP 409) and the DB index holds under
    concurrency.
13. Demotion is blocked while an active paper-exam capture lock exists.
14. Duplicate active ownership for one teacher is rejected by the DB index.
15. Historical homework/exams/marks remain readable after class release, but new authoring is
    denied.

## 13. Decisions taken (defaults)

- **D1 — one teacher per subject per class**; no co-teaching. Admin can reassign by removing the
  existing assignment first.
- **D2 — role class is admin-only; teaching assignments are teacher-CRUD** for non-role classes,
  with admin override. Admin-assigned baseline classes are visible and removable by the teacher.
- **D3 — freeze is a hard block** after 7 days, with reminders at 3 days and 1 day; only ICT admin
  can unfreeze after that.
- **D4 — demotion is two explicit steps**; coordinator → CTeacher keeps the class, CTeacher →
  NORMAL releases it.
- **D5 — one coordinator per grade** enforced by both service lock and partial unique index.
- **D6 — paper-exam capture rules are independent** of teaching assignments and remain unchanged.
- **D7 — subject codes come from the school/grade config** (`traditional_subject_configs` fallback
  to the `subjects` catalogue).
- **D8 — frozen teachers get their own tab** in Admin → Users & Teachers (`admin-users`), beside
  Pending Teachers and Managed. It is shown to the school ICT admin only.
- **D9 — only the school ICT admin can unfreeze**; the teacher has no self-unfreeze path.
  Unfreezing without a class assignment starts a fresh 7-day deadline rather than exempting the
  account.
