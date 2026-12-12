package com.afrithecus.brainbox.api.attendance.model

/**
 * Attendance status. The explicit permission statuses replace the old blanket
 * EXCUSED value; EXCUSED stays readable for rows written by older clients and is
 * migrated to ABSENT_WITH_PERMISSION by V83.
 *
 * Rate semantics (shared with AttendanceService and the web AttendanceDomain):
 * PRESENT, LATE and LATE_WITH_PERMISSION count as attended; ABSENT counts
 * against the rate; ABSENT_WITH_PERMISSION (and legacy EXCUSED) are excluded
 * from both sides, while LATE_WITH_PERMISSION still counts as present.
 */
enum class AttendanceStatus {
    PRESENT,
    ABSENT,
    LATE,
    ABSENT_WITH_PERMISSION,
    LATE_WITH_PERMISSION,

    /** @deprecated legacy value, migrated to ABSENT_WITH_PERMISSION by V83. */
    EXCUSED,
    ;

    /** Letter used in the printed monthly register (P/L/A/AP/LP). */
    val letter: String
        get() = when (this) {
            PRESENT -> "P"
            LATE -> "L"
            ABSENT -> "A"
            ABSENT_WITH_PERMISSION, EXCUSED -> "AP"
            LATE_WITH_PERMISSION -> "LP"
        }
}

/** Risk tier shared by the attendance-performance intelligence (doc 04 §4.4). */
enum class AttendanceRiskTier { LOW, MEDIUM, HIGH, CRITICAL }

/** Attendance-vs-performance quadrant (doc 04 §4.4). */
enum class AttendancePerformanceQuadrant {
    HIGH_ATTEND_HIGH_PERF,
    HIGH_ATTEND_LOW_PERF,
    LOW_ATTEND_HIGH_PERF,
    LOW_ATTEND_LOW_PERF,
}

/** Trend direction for a learner's attendance (doc 04 §4.4). */
enum class AttendanceTrendDirection { UP, DOWN, STABLE }

/** Chronic absenteeism alert severity. */
enum class AttendanceAlertSeverity { LOW, MEDIUM, HIGH }


/** Printed export shape: the legacy aggregate sheet or the monthly register grid. */
enum class AttendanceExportFormat {
    SUMMARY,
    REGISTER,
    ;

    companion object {
        fun parse(raw: String?): AttendanceExportFormat =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: SUMMARY
    }
}
