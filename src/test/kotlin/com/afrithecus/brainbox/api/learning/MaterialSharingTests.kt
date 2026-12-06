package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.classchat.entity.ClassGroupEntity
import com.afrithecus.brainbox.api.classchat.entity.ClassGroupMessageEntity
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMessageRepository
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.web.MaterialUpdateRequest
import com.afrithecus.brainbox.api.learning.web.TeacherContentPayload
import com.afrithecus.brainbox.api.learning.web.TeacherPostPayload
import com.afrithecus.brainbox.api.messaging.MessagingService
import com.afrithecus.brainbox.api.messaging.web.TeacherSendMessageRequest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * A material shared through a message is persisted on the message row and appears
 * in the teacher usage panel. The sender must be able to read the material.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class MaterialSharingTests(
    @Autowired private val contentService: TeacherContentService,
    @Autowired private val messagingService: MessagingService,
    @Autowired private val groupMessages: ClassGroupMessageRepository,
    @Autowired private val groups: ClassGroupRepository,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
) {

    private fun school(name: String): UUID = schools.save(SchoolEntity().apply {
        this.name = name
        county = "Nairobi"
    }).id

    private fun teacher(phone: String, schoolId: UUID): UserEntity = users.save(UserEntity().apply {
        phoneNumber = phone
        email = phone + "@share.test"
        name = "Share Teacher"
        role = Role.TEACHER
        this.schoolId = schoolId
        isActive = true
        isVerified = true
    })

    private fun material(owner: UserEntity): String {
        val postId = UUID.randomUUID().toString()
        val materialId = UUID.randomUUID().toString()
        val post = contentService.createPost(owner, TeacherPostPayload(
            id = postId,
            title = "Shared algebra notes",
            subject = "MATHEMATICS",
            gradeLevel = "8",
            description = "A material shared through messages.",
            scope = "SCHOOL_GRADE_CLASS",
            visibility = "PRIVATE",
            status = "DRAFT",
        ))
        contentService.updateMaterial(owner, materialId, MaterialUpdateRequest(
            post = post,
            content = TeacherContentPayload(
                id = materialId,
                postId = postId,
                type = "NOTES",
                title = "Shared algebra notes",
                content = "Solve for x.",
            ),
        ))
        return materialId
    }

    @Test
    fun `direct message keeps the material reference and usage lists it`() {
        val schoolId = school("Share School")
        val owner = teacher("0744900101", schoolId)
        val colleague = teacher("0744900102", schoolId)
        val materialId = material(owner)

        val payload = messagingService.teacherSend(owner, TeacherSendMessageRequest(
            audienceType = "INDIVIDUAL",
            recipientId = colleague.id.toString(),
            subject = "Revision notes",
            body = "Please use this material.",
            relatedMaterialId = materialId,
        ), null)
        check(payload.relatedMaterialId == materialId) { "the message payload must keep the material reference" }

        val usage = contentService.usage(owner, materialId)
        check(usage.messages.any { it.kind == "MESSAGE" && it.id == payload.id }) {
            "the sent message must appear in the material usage panel"
        }
        check(usage.total >= 1)
    }

    @Test
    fun `class group message usage is included`() {
        val schoolId = school("Share Group School")
        val owner = teacher("0744900103", schoolId)
        val materialId = material(owner)
        val group = groups.save(ClassGroupEntity().apply {
            teacherId = owner.id
            teacherName = owner.name
            name = "Material share group"
            scope = "GRADE"
            gradeLevel = "Grade 8"
            audience = "STUDENTS"
            this.schoolId = schoolId
        })
        val groupId = group.id
        groupMessages.save(ClassGroupMessageEntity().apply {
            this.groupId = groupId
            senderId = owner.id
            senderName = owner.name
            senderRole = "TEACHER"
            text = "Here are the notes"
            relatedMaterialId = materialId
        })

        val usage = contentService.usage(owner, materialId)
        check(usage.messages.any { it.kind == "CLASS_MESSAGE" && it.classId == groupId.toString() }) {
            "a group message sharing the material must appear in usage"
        }
    }
}
