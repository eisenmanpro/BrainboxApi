package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classchat.entity.ClassGroupEntity
import com.afrithecus.brainbox.api.classchat.entity.ClassGroupMemberEntity
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMemberRepository
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupRepository
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Role-change space transfer: chat groups follow the class/grade, history stays put. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class RoleChangeTransferTests(
    @Autowired private val transfers: RoleChangeTransferService,
    @Autowired private val groups: ClassGroupRepository,
    @Autowired private val members: ClassGroupMemberRepository,
    @Autowired private val classes: TeacherClassRepository,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {
    private lateinit var schoolId: UUID
    private lateinit var ictAdmin: UserEntity
    private lateinit var oldTeacher: UserEntity
    private lateinit var newTeacher: UserEntity
    private lateinit var classId: UUID

    @BeforeEach
    fun setUp() {
        schoolId = schools.save(SchoolEntity().apply { name = "Transfer School"; isActive = true }).id
        ictAdmin = account("ICT Admin", SubRole.ICT_ADMIN)
        oldTeacher = account("Old Owner", SubRole.CTEACHER)
        newTeacher = account("New Owner", SubRole.CTEACHER)
        classId = classes.save(TeacherClassEntity().apply {
            name = "Blue"
            gradeLevel = "Grade 4"
            schoolId = this@RoleChangeTransferTests.schoolId
            subject = "General"
            isActive = true
        }).id
    }

    @Test
    fun `class chat group moves to the new class owner and keeps its members`() {
        val group = group("Blue Chat", "CLASS", null, oldTeacher)
        members.save(member(group.id, oldTeacher))
        transfers.classOwnerChanged(schoolId, classId, oldTeacher.id, newTeacher.id)
        val saved = groups.findById(group.id).orElseThrow()
        check(saved.teacherId == newTeacher.id)
        check(saved.teacherName == "New Owner")
        check(members.findByGroupIdAndMemberId(group.id, oldTeacher.id) == null)
        check(members.findByGroupIdAndMemberId(group.id, newTeacher.id) != null)
    }

    @Test
    fun `grade group moves to the new coordinator only`() {
        val group = group("Grade 4", "GRADE", "Grade 4", oldTeacher)
        transfers.coordinatorChanged(schoolId, "Grade 4", oldTeacher.id, newTeacher.id)
        check(groups.findById(group.id).orElseThrow().teacherId == newTeacher.id)
        check(groups.findById(group.id).orElseThrow().scope == "GRADE")
    }

    @Test
    fun `an unowned class group falls back to the ICT admin`() {
        val group = group("Orphan Chat", "CLASS", null, oldTeacher)
        transfers.classOwnerChanged(schoolId, classId, oldTeacher.id, null)
        check(groups.findById(group.id).orElseThrow().teacherId == ictAdmin.id)
    }

    private fun group(name: String, scope: String, grade: String?, owner: UserEntity) =
        groups.save(ClassGroupEntity().apply {
            this.name = name
            this.scope = scope
            this.classId = if (scope == "CLASS") this@RoleChangeTransferTests.classId else null
            gradeLevel = grade
            teacherId = owner.id
            teacherName = owner.name
            audience = "STUDENTS"
            schoolId = this@RoleChangeTransferTests.schoolId
        })

    private fun member(groupId: UUID, user: UserEntity) = ClassGroupMemberEntity().apply {
        this.groupId = groupId
        memberId = user.id
        memberName = user.name
        memberRole = "TEACHER"
    }

    private fun account(name: String, subRole: SubRole?): UserEntity {
        val suffix = (100000..999999).random()
        return users.save(UserEntity().apply {
            phoneNumber = "07" + suffix
            email = "tr" + suffix + "@transfer.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            this.name = name
            role = Role.TEACHER
            this.subRole = subRole
            schoolId = this@RoleChangeTransferTests.schoolId
            verificationStatus = AccountStatus.VERIFIED
            isVerified = true
            isActive = true
        })
    }
}
