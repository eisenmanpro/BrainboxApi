package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classchat.entity.ClassGroupEntity
import com.afrithecus.brainbox.api.classchat.entity.ClassGroupMemberEntity
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMemberRepository
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupRepository
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.timetable.repository.HouseGroupRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Role-change side effects for shared spaces (plan §11). Direct messages and existing
 * notifications belong to the account and are never re-addressed; what moves is ownership of
 * the spaces created for a class or a grade, so the group keeps its history and the teacher who
 * takes over the class can moderate it.
 */
@Service
class RoleChangeTransferService(
    private val classGroups: ClassGroupRepository,
    private val classGroupMembers: ClassGroupMemberRepository,
    private val houseGroups: HouseGroupRepository,
    private val users: UserRepository,
    private val notifications: NotificationService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Called after a class gains or loses its owning teacher. */
    @Transactional
    fun classOwnerChanged(schoolId: UUID, classId: UUID?, oldOwnerId: UUID?, newOwnerId: UUID?) {
        if (oldOwnerId != null && oldOwnerId == newOwnerId) return
        val newOwner = newOwnerId?.let { users.findById(it).orElse(null) }
        val fallback = ictAdmin(schoolId)
        val target = newOwner ?: fallback
        if (target == null) {
            log.warn("No ICT admin to receive class groups for class {} in school {}", classId, schoolId)
            return
        }
        if (classId != null) {
            classGroups.findAllByClassId(classId)
                .filter { it.scope != "SCHOOL" && (oldOwnerId == null || it.teacherId == oldOwnerId) }
                .forEach { group ->
                    transfer(group, target, oldOwnerId)
                }
            houseGroups.findAllByClassIdAndSchoolId(classId.toString(), schoolId).forEach { house ->
                if (house.teacherId == oldOwnerId || oldOwnerId == null) {
                    house.teacherId = target.id
                    houseGroups.save(house)
                }
            }
        }
        if (newOwner != null) {
            notifications.notifyUser(
                newOwner.id,
                "You now manage a class",
                "You took over a class. Its chat group and house groups moved with the class; their history is intact.",
                actionRoute = "teacher-class-groups",
                actionLabel = "Open Class Groups",
            )
        }
    }

    /** Called after the coordinator of a grade changes. */
    @Transactional
    fun coordinatorChanged(schoolId: UUID, gradeLevel: String?, oldCoordinatorId: UUID?, newCoordinatorId: UUID?) {
        if (gradeLevel.isNullOrBlank() || oldCoordinatorId == newCoordinatorId) return
        val newOwner = newCoordinatorId?.let { users.findById(it).orElse(null) } ?: ictAdmin(schoolId) ?: return
        classGroups.findAllBySchoolIdAndScopeAndGradeLevelOrderByUpdatedAtDesc(schoolId, "GRADE", gradeLevel)
            .filter { oldCoordinatorId == null || it.teacherId == oldCoordinatorId }
            .forEach { group -> transfer(group, newOwner, oldCoordinatorId) }
        if (newCoordinatorId != null) {
            notifications.notifyUser(
                newCoordinatorId,
                "You now coordinate " + gradeLevel,
                "Grade chat groups for " + gradeLevel + " moved to you. Message history is unchanged.",
                actionRoute = "teacher-class-groups",
                actionLabel = "Open Class Groups",
            )
        }
    }

    /** Direct messages and notification rows are account history: they stay with the account. */
    fun accountHistoryNote(): String =
        "Direct messages and delivered notifications remain attached to the teacher's account; only group ownership moves."

    private fun transfer(group: ClassGroupEntity, target: com.afrithecus.brainbox.api.identity.entity.UserEntity, oldOwnerId: UUID?) {
        val previous = group.teacherId
        group.teacherId = target.id
        group.teacherName = target.name
        classGroups.save(group)
        if (previous != target.id) {
            classGroupMembers.findByGroupIdAndMemberId(group.id, previous)
                ?.takeIf { canDropMember(previous) }
                ?.let { classGroupMembers.delete(it) }
        }
        if (classGroupMembers.findByGroupIdAndMemberId(group.id, target.id) == null) {
            classGroupMembers.save(ClassGroupMemberEntity().apply {
                groupId = group.id
                memberId = target.id
                memberName = target.name
                memberRole = "TEACHER"
            })
        }
        if (oldOwnerId != null && oldOwnerId != target.id) {
            notifications.notifyUser(
                oldOwnerId,
                "A group was transferred",
                "You no longer manage the group \"" + group.name + "\". Its history stayed with the group.",
                actionRoute = "teacher-class-groups",
                actionLabel = "Open Class Groups",
            )
        }
    }

    private fun canDropMember(userId: UUID): Boolean {
        val user = users.findById(userId).orElse(null) ?: return false
        return !(user.role == Role.TEACHER && user.subRole == SubRole.ICT_ADMIN)
    }

    private fun ictAdmin(schoolId: UUID) =
        users.findAllBySchoolIdAndSubRoleAndIsActiveTrue(schoolId, SubRole.ICT_ADMIN).firstOrNull()
}
