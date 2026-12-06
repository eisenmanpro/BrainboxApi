package com.afrithecus.brainbox.api.learning.model

/** Content scope (doc 03 §1.2). */
enum class LearningScope { GLOBAL, SCHOOL, SCHOOL_GRADE_CLASS }

/**
 * Material-library visibility. Scope is kept for Android compatibility; new web
 * material writes also carry this explicit value. Class/learner distribution is
 * an assignment concern, not a library-visibility value.
 */
enum class MaterialVisibility {
    PRIVATE,
    SCHOOL,
    GRADE,
    GLOBAL;

    companion object {
        fun from(raw: String?): MaterialVisibility? =
            raw?.trim()?.uppercase()?.let { value ->
                entries.firstOrNull { it.name == value }
            }

        fun fromScope(scope: LearningScope): MaterialVisibility = when (scope) {
            LearningScope.GLOBAL -> GLOBAL
            LearningScope.SCHOOL -> SCHOOL
            LearningScope.SCHOOL_GRADE_CLASS -> PRIVATE
        }
    }
}

/** Content block shapes (doc 03 content model). */
enum class ContentType { NOTES, VIDEO, QUIZ, DIAGRAM, DOCUMENT }
