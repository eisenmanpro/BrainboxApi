package com.afrithecus.brainbox.api.classes.repository

import com.afrithecus.brainbox.api.classes.entity.TeacherClassSubjectEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface TeacherClassSubjectRepository : JpaRepository<TeacherClassSubjectEntity, UUID> {

    fun findAllByTeacherIdOrderByCreatedAtAsc(teacherId: UUID): List<TeacherClassSubjectEntity>

    fun findAllByClassIdOrderBySubjectCodeAsc(classId: UUID): List<TeacherClassSubjectEntity>

    fun findAllByTeacherIdAndClassId(teacherId: UUID, classId: UUID): List<TeacherClassSubjectEntity>

    fun findAllByTeacherIdIn(teacherIds: Collection<UUID>): List<TeacherClassSubjectEntity>

    fun existsByClassIdAndSubjectCode(classId: UUID, subjectCode: String): Boolean

    fun findByClassIdAndSubjectCode(classId: UUID, subjectCode: String): TeacherClassSubjectEntity?

    fun deleteAllByTeacherIdAndClassId(teacherId: UUID, classId: UUID)

    fun deleteAllByClassId(classId: UUID)
}
