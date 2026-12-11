package com.afrithecus.brainbox.api.auth

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Learner signup policy. Production requires the Class Teacher Code so school, grade and
 * class come from the code and a learner never picks a school. The flag exists only for a
 * migration window / the legacy test profile; the new clients always send the code.
 */
@ConfigurationProperties(prefix = "app.auth.student-signup")
data class StudentSignupProperties(
    val requireCtc: Boolean = true,
)
