package com.afrithecus.brainbox.api.contract

import com.afrithecus.brainbox.api.classes.TeacherAccessPolicy
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.contract.entity.LearningContractCommitmentEntity
import com.afrithecus.brainbox.api.contract.entity.LearningContractEntity
import com.afrithecus.brainbox.api.contract.entity.LearningContractFocusAreaEntity
import com.afrithecus.brainbox.api.contract.repository.ContractTemplateRepository
import com.afrithecus.brainbox.api.contract.repository.LearningContractCommitmentRepository
import com.afrithecus.brainbox.api.contract.repository.LearningContractFocusAreaRepository
import com.afrithecus.brainbox.api.contract.repository.LearningContractRepository
import com.afrithecus.brainbox.api.contract.web.BulkContractFailure
import com.afrithecus.brainbox.api.contract.web.BulkCreateLearningContractsRequest
import com.afrithecus.brainbox.api.contract.web.BulkCreateLearningContractsResult
import com.afrithecus.brainbox.api.contract.web.ClassContractAnalyticsPayload
import com.afrithecus.brainbox.api.contract.web.ContractAnalyticsPayload
import com.afrithecus.brainbox.api.contract.web.ContractCommitmentPayload
import com.afrithecus.brainbox.api.contract.web.ContractCommitmentProgressPayload
import com.afrithecus.brainbox.api.contract.web.ContractEvidencePayload
import com.afrithecus.brainbox.api.contract.web.ContractFocusAreaPayload
import com.afrithecus.brainbox.api.contract.web.ContractLearnerAnalyticsPayload
import com.afrithecus.brainbox.api.contract.web.ContractTemplatePayload
import com.afrithecus.brainbox.api.contract.web.LearningContractPayload
import com.afrithecus.brainbox.api.cbcratings.repository.CbcStrandRepository
import com.afrithecus.brainbox.api.curriculum.repository.SubjectRepository
import com.afrithecus.brainbox.api.identity.GradeAuthority
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.notification.model.NotificationType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.UUID

/**
 * Teacher learning contracts (doc 04 section 11): CRUD, bulk assignment, focus
 * areas, commitment completion, evidence analytics, student/parent reminders and
 * the template catalogue. Writes are idempotent on the client id for the offline
 * outbox; a bulk create derives a stable client id per learner.
 */
@Service
class LearningContractService(
    private val contractRepository: LearningContractRepository,
    private val commitmentRepository: LearningContractCommitmentRepository,
    private val focusAreaRepository: LearningContractFocusAreaRepository,
    private val templateRepository: ContractTemplateRepository,
    private val userRepository: UserRepository,
    private val classRepository: TeacherClassRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val subjectRepository: SubjectRepository,
    private val strandRepository: CbcStrandRepository,
    private val accessPolicy: TeacherAccessPolicy,
    private val gradeAuthority: GradeAuthority,
    private val evidenceService: LearningContractEvidenceService,
    private val notificationService: NotificationService,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun list(
        teacher: UserEntity,
        classIdRaw: String? = null,
        gradeLevel: String? = null,
        termRaw: String? = null,
        subject: String? = null,
        strand: String? = null,
        statusRaw: String? = null,
        query: String? = null,
    ): List<LearningContractPayload> {
        requireTeacher(teacher)
        val classFilter = classIdRaw?.trim()?.takeIf { it.isNotEmpty() }?.let { parseUuid(it, "classId") }
        val status = statusRaw?.trim()?.takeIf { it.isNotEmpty() }?.let(::validateStatus)
        val wantedTerm = canonicalTerm(termRaw)
        val wantedGrade = normalizeGrade(gradeLevel)
        val wantedSubject = subject?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val wantedStrand = strand?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val search = query?.trim()?.lowercase(Locale.ROOT).orEmpty()

        return contractRepository.findAllByTeacherIdOrderByLastUpdatedDesc(teacher.id)
            .asSequence()
            .map(::payload)
            .filter { contract ->
                if (classFilter != null && contract.classId != classFilter.toString()) return@filter false
                if (status != null && contract.status != status) return@filter false
                if (wantedTerm.isNotEmpty() && canonicalTerm(contract.term) != wantedTerm) return@filter false
                if (wantedGrade.isNotEmpty()) {
                    val grade = normalizeGrade(contract.gradeLevel.ifBlank { contract.learnerGrade })
                    if (grade != wantedGrade) return@filter false
                }
                if (wantedSubject.isNotEmpty() && contract.focusAreas.none {
                        it.subjectCode.lowercase(Locale.ROOT) == wantedSubject ||
                            it.subjectName.lowercase(Locale.ROOT) == wantedSubject
                    }
                ) return@filter false
                if (wantedStrand.isNotEmpty() && contract.focusAreas.none {
                        (it.strandCode ?: "").lowercase(Locale.ROOT) == wantedStrand ||
                            (it.strandName ?: "").lowercase(Locale.ROOT) == wantedStrand
                    }
                ) return@filter false
                if (search.isNotEmpty()) {
                    val haystack = listOf(
                        contract.title,
                        contract.learnerName ?: "",
                        contract.learnerAdmissionNumber ?: "",
                        contract.childId,
                        contract.term,
                    ).joinToString(" ").lowercase(Locale.ROOT)
                    if (!haystack.contains(search)) return@filter false
                }
                true
            }
            .toList()
    }

    @Transactional(readOnly = true)
    fun get(teacher: UserEntity, contractIdRaw: String): LearningContractPayload {
        requireTeacher(teacher)
        return payload(requireOwned(teacher, contractIdRaw))
    }

    @Transactional
    fun create(teacher: UserEntity, request: LearningContractPayload): LearningContractPayload {
        requireTeacher(teacher)
        val clientId = request.id.trim().takeIf { it.isNotEmpty() } ?: "lc_" + UUID.randomUUID()
        val existing = contractRepository.findByClientId(clientId)
        if (existing != null && existing.teacherId != teacher.id) throw forbidden("Not your learning contract")
        val child = requireLearner(request.childId)
        val (clazz, gradeLevel) = resolveClassAndGrade(teacher, request.classId, child)
        val focusAreas = normalizeFocusAreas(request.focusAreas, gradeLevel)
        val entity = existing ?: LearningContractEntity().apply {
            this.clientId = clientId
            teacherId = teacher.id
        }
        apply(entity, request, teacher, child, clazz, gradeLevel, focusAreas, existing == null)
        contractRepository.saveAndFlush(entity)
        replaceFocusAreas(entity, focusAreas)
        replaceCommitments(entity, request.commitments)
        return payload(entity)
    }

    @Transactional
    fun update(teacher: UserEntity, contractIdRaw: String, request: LearningContractPayload): LearningContractPayload {
        requireTeacher(teacher)
        val entity = requireOwned(teacher, contractIdRaw)
        val child = requireLearner(request.childId.ifBlank { entity.childId.toString() })
        val (clazz, gradeLevel) = resolveClassAndGrade(teacher, request.classId.ifBlank { entity.classId?.toString() ?: "" }, child)
        val focusAreas = normalizeFocusAreas(request.focusAreas, gradeLevel)
        apply(entity, request, teacher, child, clazz, gradeLevel, focusAreas, false)
        contractRepository.saveAndFlush(entity)
        replaceFocusAreas(entity, focusAreas)
        replaceCommitments(entity, request.commitments)
        return payload(entity)
    }

    /**
     * One contract per learner from the same reviewed wizard payload. Client ids
     * are derived from the base id plus the learner's position so an outbox replay
     * updates the same rows instead of duplicating them.
     */
    @Transactional
    fun bulkCreate(teacher: UserEntity, request: BulkCreateLearningContractsRequest): BulkCreateLearningContractsResult {
        requireTeacher(teacher)
        val childIds = request.childIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (childIds.isEmpty()) throw invalidArgument("Select at least one learner")
        if (childIds.size > MAX_BULK) throw invalidArgument("A bulk contract can cover at most $MAX_BULK learners")
        val base = request.contract
        val baseId = base.id.trim().takeIf { it.isNotEmpty() } ?: ("lc_" + UUID.randomUUID())
        val created = mutableListOf<LearningContractPayload>()
        val failed = mutableListOf<BulkContractFailure>()
        childIds.forEachIndexed { index, childId ->
            try {
                val id = if (childIds.size == 1 && base.id.isNotBlank()) {
                    base.id.trim()
                } else {
                    (baseId + "_" + (index + 1)).take(80)
                }
                created += create(teacher, base.copy(id = id, childId = childId))
            } catch (error: ApiException) {
                failed += BulkContractFailure(childId, error.message ?: "Could not create this contract")
            }
        }
        return BulkCreateLearningContractsResult(created = created, failed = failed)
    }

    /** Repeat-safe: an unknown contract is treated as already deleted. */
    @Transactional
    fun delete(teacher: UserEntity, contractIdRaw: String) {
        requireTeacher(teacher)
        val entity = resolveOwned(teacher, contractIdRaw) ?: return
        contractRepository.delete(entity)
    }

    @Transactional
    fun updateCommitment(
        teacher: UserEntity,
        contractIdRaw: String,
        commitmentIdRaw: String,
        isCompleted: Boolean,
        notes: String?,
    ): LearningContractPayload {
        requireTeacher(teacher)
        val contract = requireOwned(teacher, contractIdRaw)
        val commitment = resolveCommitment(contract.id, commitmentIdRaw)
            ?: throw notFound("Commitment not found")
        commitment.isCompleted = isCompleted
        if (notes != null) commitment.notes = notes.trim().takeIf { it.isNotEmpty() }
        commitment.completionDate = if (isCompleted) clock.instant() else null
        commitmentRepository.saveAndFlush(commitment)
        contract.lastUpdated = clock.instant()
        contractRepository.saveAndFlush(contract)
        return payload(contract)
    }

    @Transactional
    fun remind(teacher: UserEntity, contractIdRaw: String, partyRaw: String) {
        requireTeacher(teacher)
        val contract = requireOwned(teacher, contractIdRaw)
        val party = partyRaw.trim().lowercase(Locale.ROOT)
        val child = userRepository.findById(contract.childId).orElse(null)
            ?: throw notFound("Learner not found")
        val targets = when (party) {
            "all", "both" -> listOfNotNull(child.id, child.parentUserId).distinct()
            "student", "learner" -> listOf(child.id)
            "parent", "guardian" -> listOf(child.parentUserId ?: throw invalidArgument("Learner has no linked parent"))
            "teacher" -> throw invalidArgument("Reminders go to the learner or parent, not the teacher")
            else -> throw invalidArgument("party must be student, parent or all")
        }
        if (targets.isEmpty()) throw invalidArgument("There is nobody to remind on this contract")
        targets.forEach { recipient ->
            val isParent = recipient == child.parentUserId
            val who = if (isParent) "parent" else "student"
            notificationService.notifyUser(
                userId = recipient,
                title = "Learning contract reminder",
                message = "Please review the learning contract for " + child.name + " (" + termLabel(contract.term) + ").",
                type = NotificationType.SYSTEM,
                actionRoute = "learning_contracts",
                actionLabel = "View",
                metadata = mapOf(
                    "contractId" to contract.id.toString(),
                    "party" to who,
                ),
            )
        }
    }

    /** Staff-facing read: the learner's most recently updated contract, if any. */
    @Transactional(readOnly = true)
    fun latestForChild(childId: UUID): LearningContractPayload? =
        contractRepository.findAllByChildIdOrderByLastUpdatedDesc(childId).firstOrNull()?.let(::payload)

    @Transactional(readOnly = true)
    fun templates(): List<ContractTemplatePayload> =
        templateRepository.findAllByOrderByCategoryAscTitleAsc().map { template ->
            ContractTemplatePayload(
                id = template.id.toString(),
                title = template.title,
                description = template.description,
                category = template.category,
                subjectCode = template.subjectCode,
                subjectName = template.subjectName,
                strandCode = template.strandCode,
                strandName = template.strandName,
                defaultReviewCadence = template.defaultReviewCadence,
                defaultCommitments = parseCommitments(template.defaultCommitments),
            )
        }

    // ------------------------------------------------------------ analytics

    @Transactional(readOnly = true)
    fun analytics(teacher: UserEntity, contractIdRaw: String): ContractAnalyticsPayload {
        requireTeacher(teacher)
        val contract = requireOwned(teacher, contractIdRaw)
        return contractAnalytics(contract)
    }

    @Transactional(readOnly = true)
    fun classAnalytics(teacher: UserEntity, classIdRaw: String, termRaw: String?): ClassContractAnalyticsPayload {
        requireTeacher(teacher)
        val clazz = requireClass(teacher, classIdRaw)
        val term = canonicalTerm(termRaw).takeIf { it.isNotEmpty() }
        val roster = rosterIds(clazz)
        val names = userRepository.findAllById(roster).associateBy { it.id }
        val contracts = (contractRepository.findAllByClassIdOrderByLastUpdatedDesc(clazz.id) +
            contractRepository.findAllByTeacherIdOrderByLastUpdatedDesc(teacher.id)
                .filter { it.classId == null && it.childId in roster })
            .filter { it.childId in roster }
            .distinctBy { it.id }
        val byLearner = contracts.groupBy { it.childId }
        val evidence = evidenceService.collect(roster, term, null, null)
        val summary = evidenceService.summarize(evidence)
        val evidenceByLearner = evidence.groupBy { it.learnerId }
        val learners = roster.mapNotNull { learnerId ->
            val learner = names[learnerId] ?: return@mapNotNull null
            val rows = evidenceByLearner[learnerId].orEmpty()
            val learnerSummary = evidenceService.summarize(rows)
            val learnerContracts = byLearner[learnerId].orEmpty()
            ContractLearnerAnalyticsPayload(
                childId = learnerId.toString(),
                learnerName = learner.name,
                admissionNumber = learner.studentAdmissionNumber,
                gradeLevel = learner.gradeLevel ?: clazz.gradeLevel,
                className = clazz.name,
                contractCount = learnerContracts.size,
                overallScore = learnerSummary.overallScore,
                sampleSize = learnerSummary.sampleSize,
                trendStatus = evidenceService.trendStatus(rows),
                trend = learnerSummary.trend,
                weakStrands = learnerSummary.weakAreas.take(3).map { it.strandName },
                focusSubjects = learnerContracts
                    .flatMap { focusAreas(it.id) }
                    .map { it.subjectName }
                    .distinct()
                    .sorted(),
                lastUpdated = learnerContracts.maxOfOrNull { it.lastUpdated.toEpochMilli() } ?: 0,
            )
        }.sortedBy { it.learnerName.lowercase(Locale.ROOT) }
        return ClassContractAnalyticsPayload(
            classId = clazz.id.toString(),
            className = clazz.name,
            gradeLevel = clazz.gradeLevel,
            term = term,
            generatedAt = clock.millis(),
            contractCount = contracts.size,
            learnerCount = roster.size,
            learnersWithContracts = contracts.map { it.childId }.distinct().size,
            hasEvidence = summary.hasEvidence,
            overallScore = summary.overallScore,
            sampleSize = summary.sampleSize,
            trend = summary.trend,
            subjects = summary.subjects,
            strands = summary.strands,
            sources = summary.sources,
            weakAreas = summary.weakAreas,
            learners = learners,
        )
    }

    private fun contractAnalytics(contract: LearningContractEntity): ContractAnalyticsPayload {
        val child = userRepository.findById(contract.childId).orElse(null)
        val clazz = contract.classId?.let { classRepository.findById(it).orElse(null) }
        val focus = focusAreas(contract.id)
        val all = evidenceService.collect(
            learnerIds = setOf(contract.childId),
            term = contract.term,
            from = contract.startDate,
            to = contract.endDate,
        )
        val evidence = evidenceService.filterForFocus(all, focus)
        val summary = evidenceService.summarize(evidence)
        val commitments = commitmentRepository.findAllByContractIdOrderBySortOrderAsc(contract.id)
        val completed = commitments.count { it.isCompleted }
        val overdue = commitments.count { !it.isCompleted && it.dueDate != null && it.dueDate!!.isBefore(clock.instant()) }
        return ContractAnalyticsPayload(
            contractId = contract.clientId,
            childId = contract.childId.toString(),
            learnerName = child?.name,
            title = contract.title,
            term = contract.term,
            status = contract.status,
            reviewCadence = contract.reviewCadence,
            className = clazz?.name,
            gradeLevel = contract.gradeLevel ?: child?.gradeLevel,
            from = contract.startDate.toEpochMilli(),
            to = contract.endDate.toEpochMilli(),
            hasEvidence = summary.hasEvidence,
            overallScore = summary.overallScore,
            sampleSize = summary.sampleSize,
            trend = summary.trend,
            subjects = summary.subjects,
            strands = summary.strands,
            sources = summary.sources,
            weakAreas = summary.weakAreas,
            evidence = evidence.take(60).map { row ->
                ContractEvidencePayload(
                    id = row.id,
                    source = row.source,
                    sourceLabel = row.sourceLabel,
                    title = row.title,
                    date = row.at.toEpochMilli(),
                    score = row.score,
                    rawScore = row.rawScore,
                    maxScore = row.maxScore,
                    subject = row.subject,
                    strandCode = row.strandCode,
                    strandName = row.strandName,
                )
            },
            commitments = ContractCommitmentProgressPayload(
                completed = completed,
                total = commitments.size,
                progress = if (commitments.isEmpty()) 0.0 else completed.toDouble() / commitments.size,
                overdue = overdue,
            ),
            generatedAt = clock.millis(),
        )
    }

    // ------------------------------------------------------------ internals

    private fun apply(
        entity: LearningContractEntity,
        request: LearningContractPayload,
        teacher: UserEntity,
        child: UserEntity,
        clazz: TeacherClassEntity?,
        gradeLevel: String?,
        focusAreas: List<ContractFocusAreaPayload>,
        isNew: Boolean,
    ) {
        entity.teacherId = teacher.id
        entity.childId = child.id
        entity.classId = clazz?.id
        entity.gradeLevel = gradeLevel
        entity.term = canonicalTerm(request.term).ifEmpty { "TERM_1" }
        entity.status = validateStatus(request.status)
        entity.reviewCadence = validateCadence(request.reviewCadence)
        entity.title = request.title.trim().takeIf { it.isNotEmpty() }
            ?: defaultTitle(focusAreas)
        if (entity.title.length > TITLE_MAX) throw invalidArgument("Contract title must be $TITLE_MAX characters or fewer")
        entity.notes = request.notes?.trim()?.takeIf { it.isNotEmpty() }
        if ((entity.notes?.length ?: 0) > NOTES_MAX) throw invalidArgument("Notes must be $NOTES_MAX characters or fewer")

        val start = when {
            request.startDate > 0 -> Instant.ofEpochMilli(request.startDate)
            !isNew -> entity.startDate
            else -> clock.instant()
        }
        val end = when {
            request.endDate > 0 -> Instant.ofEpochMilli(request.endDate)
            !isNew -> entity.endDate
            else -> start.plus(Duration.ofDays(90))
        }
        if (end.isBefore(start)) throw invalidArgument("End date must be on or after the start date")
        entity.startDate = start
        entity.endDate = end
        entity.lastUpdated = if (request.lastUpdated > 0) Instant.ofEpochMilli(request.lastUpdated) else clock.instant()
    }

    private fun defaultTitle(focusAreas: List<ContractFocusAreaPayload>): String {
        val subjects = focusAreas.map { it.subjectName }.filter { it.isNotBlank() }.distinct()
        return when {
            subjects.isEmpty() -> "Learning support plan"
            subjects.size == 1 -> subjects.first() + " support plan"
            else -> subjects.first() + " and " + subjects.size + " more learning plan"
        }.take(TITLE_MAX)
    }

    /**
     * Resolve and validate the contract's class and learner. A learner must already
     * be in the teacher's class/roster; the contract cannot attach a stranger.
     */
    private fun resolveClassAndGrade(
        teacher: UserEntity,
        classIdRaw: String,
        learner: UserEntity,
    ): Pair<TeacherClassEntity?, String?> {
        val reachable = reachableClasses(teacher)
        val requestedClassId = classIdRaw.trim().takeIf { it.isNotEmpty() }?.let { parseUuid(it, "classId") }
        if (requestedClassId != null) {
            val clazz = classRepository.findById(requestedClassId).orElse(null)
                ?: throw notFound("Class not found")
            if (reachable.none { it.id == clazz.id }) throw forbidden("Not your class")
            if (!learnerInClass(learner, clazz)) {
                throw invalidArgument("Learner is not in this class or roster")
            }
            return clazz to (clazz.gradeLevel.ifBlank { learner.gradeLevel })
        }
        val match = reachable.firstOrNull { learnerInClass(learner, it) }
            ?: throw invalidArgument("Learner is not in any of your classes or rosters")
        return match to (match.gradeLevel.ifBlank { learner.gradeLevel })
    }

    private fun reachableClasses(teacher: UserEntity): List<TeacherClassEntity> {
        val direct = accessPolicy.classesForTeacher(teacher.id).toMutableList()
        val schoolId = teacher.schoolId
        if (schoolId != null && gradeAuthority.isCoordinator(teacher)) {
            direct += classRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                .filter { gradeAuthority.overseesGrade(teacher, it.gradeLevel) }
        }
        return direct.distinctBy { it.id }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    private fun requireClass(teacher: UserEntity, classIdRaw: String): TeacherClassEntity {
        val id = parseUuid(classIdRaw, "classId")
        val clazz = classRepository.findById(id).orElse(null) ?: throw notFound("Class not found")
        val reachable = accessPolicy.classesForTeacher(teacher.id).any { it.id == clazz.id } ||
            gradeAuthority.canReachClass(teacher, clazz) ||
            accessPolicy.canAuthor(teacher.id, clazz.id)
        if (!reachable) throw forbidden("Not your class")
        return clazz
    }

    private fun learnerInClass(learner: UserEntity, clazz: TeacherClassEntity): Boolean =
        membershipRepository.findByClassIdAndStudentId(clazz.id, learner.id) != null ||
            learner.provisionedClassId == clazz.id

    private fun rosterIds(clazz: TeacherClassEntity): List<UUID> =
        (membershipRepository.findAllByClassId(clazz.id).map { it.studentId } +
            userRepository.findAllByProvisionedClassIdOrderByNameAsc(clazz.id).map { it.id }).distinct()

    private fun requireLearner(raw: String): UserEntity {
        val id = parseUuid(raw, "childId")
        val learner = userRepository.findById(id).orElse(null) ?: throw notFound("Learner not found")
        if (learner.role != Role.STUDENT) throw invalidArgument("childId must reference a learner account")
        return learner
    }

    private fun normalizeFocusAreas(
        raw: List<ContractFocusAreaPayload>,
        gradeLevel: String?,
    ): List<ContractFocusAreaPayload> {
        val out = mutableListOf<ContractFocusAreaPayload>()
        raw.forEach { area ->
            val rawCode = area.subjectCode.trim()
            val rawName = area.subjectName.trim()
            val rawStrand = area.strandCode?.trim().orEmpty()
            val rawStrandName = area.strandName?.trim().orEmpty()
            if (rawCode.isEmpty() && rawName.isEmpty() && rawStrand.isEmpty() && rawStrandName.isEmpty()) return@forEach

            val subject = when {
                rawCode.isNotEmpty() -> subjectRepository.findByCodeIgnoreCase(rawCode)
                rawName.isNotEmpty() -> subjectRepository.findByNameIgnoreCase(rawName)
                else -> null
            }
            val strandRow = when {
                rawStrand.isNotEmpty() -> strandRepository.findByCode(rawStrand.uppercase(Locale.ROOT))
                rawStrandName.isNotEmpty() -> strandRepository.findAllByOrderBySortOrderAsc()
                    .firstOrNull { it.name.equals(rawStrandName, ignoreCase = true) }
                else -> null
            }
            val strandRef = if (rawStrand.isNotEmpty() || rawStrandName.isNotEmpty()) {
                strandRow ?: throw invalidArgument(
                    "Unknown strand " + (rawStrand.ifEmpty { rawStrandName }) + "; choose a strand from the curriculum",
                )
            } else {
                null
            }
            val subjectCode = (subject?.code ?: strandRow?.subjectCode ?: rawCode).trim().uppercase(Locale.ROOT)
            val subjectName = (subject?.name ?: strandRow?.subject ?: rawName).trim()
            if (subjectCode.isEmpty() || subjectName.isEmpty()) {
                throw invalidArgument("Each focus area needs a subject from the curriculum")
            }
            if (strandRow != null && strandRow.subject.isNotBlank() &&
                !strandRow.subject.equals(subjectName, ignoreCase = true) &&
                !strandRow.subjectCode.equals(subjectCode, ignoreCase = true)
            ) {
                throw invalidArgument("Strand " + strandRow.code + " does not belong to " + subjectName)
            }
            out += ContractFocusAreaPayload(
                subjectCode = subjectCode,
                subjectName = subjectName,
                strandCode = strandRow?.code?.trim()?.uppercase(Locale.ROOT),
                strandName = strandRow?.name?.trim()?.ifEmpty { rawStrandName },
            )
        }
        return out.distinctBy { (it.subjectCode + "|" + (it.strandCode ?: "")).lowercase(Locale.ROOT) }
    }

    private fun replaceFocusAreas(contract: LearningContractEntity, focusAreas: List<ContractFocusAreaPayload>) {
        focusAreaRepository.deleteAll(focusAreaRepository.findAllByContractIdOrderBySortOrderAsc(contract.id))
        focusAreas.forEachIndexed { index, area ->
            focusAreaRepository.save(
                LearningContractFocusAreaEntity().apply {
                    contractId = contract.id
                    subjectCode = area.subjectCode
                    subjectName = area.subjectName
                    strandCode = area.strandCode
                    strandName = area.strandName
                    sortOrder = index
                },
            )
        }
    }

    private fun replaceCommitments(contract: LearningContractEntity, commitments: List<ContractCommitmentPayload>) {
        val kept = mutableSetOf<String>()
        commitments.forEachIndexed { index, commitment ->
            val key = commitment.id.trim().takeIf { it.isNotEmpty() } ?: "cm_" + UUID.randomUUID()
            kept += key
            val entity = commitmentRepository.findByContractIdAndClientId(contract.id, key)
                ?: LearningContractCommitmentEntity().apply {
                    contractId = contract.id
                    clientId = key
                }
            entity.party = commitment.party.trim().uppercase(Locale.ROOT).ifEmpty { "STUDENT" }
            if (entity.party !in PARTIES) throw invalidArgument("Unknown commitment party: " + commitment.party)
            entity.text = commitment.text.trim()
            if (entity.text.isEmpty()) throw invalidArgument("Commitment text is required")
            if (entity.text.length > COMMITMENT_TEXT_MAX) {
                throw invalidArgument("Commitment text must be $COMMITMENT_TEXT_MAX characters or fewer")
            }
            entity.isCompleted = commitment.isCompleted
            entity.dueDate = commitment.dueDate?.let(Instant::ofEpochMilli)
            entity.notes = commitment.notes?.trim()?.takeIf { it.isNotEmpty() }
            entity.completionDate = commitment.completionDate?.let(Instant::ofEpochMilli)
            entity.sortOrder = index
            commitmentRepository.save(entity)
        }
        commitmentRepository.findAllByContractIdOrderBySortOrderAsc(contract.id)
            .filter { it.clientId !in kept }
            .forEach { commitmentRepository.delete(it) }
    }

    private fun payload(entity: LearningContractEntity): LearningContractPayload {
        val child = userRepository.findById(entity.childId).orElse(null)
        val clazz = entity.classId?.let { classRepository.findById(it).orElse(null) }
        return LearningContractPayload(
            id = entity.clientId,
            childId = entity.childId.toString(),
            teacherId = entity.teacherId.toString(),
            title = entity.title,
            classId = entity.classId?.toString().orEmpty(),
            gradeLevel = entity.gradeLevel.orEmpty(),
            term = entity.term,
            reviewCadence = entity.reviewCadence,
            notes = entity.notes,
            status = entity.status,
            startDate = entity.startDate.toEpochMilli(),
            endDate = entity.endDate.toEpochMilli(),
            lastUpdated = entity.lastUpdated.toEpochMilli(),
            focusAreas = focusAreas(entity.id),
            commitments = commitmentRepository.findAllByContractIdOrderBySortOrderAsc(entity.id).map(::commitmentPayload),
            learnerName = child?.name,
            learnerGrade = child?.gradeLevel,
            learnerAdmissionNumber = child?.studentAdmissionNumber,
            learnerClass = clazz?.name,
        )
    }

    private fun focusAreas(contractId: UUID): List<ContractFocusAreaPayload> =
        focusAreaRepository.findAllByContractIdOrderBySortOrderAsc(contractId).map {
            ContractFocusAreaPayload(
                subjectCode = it.subjectCode,
                subjectName = it.subjectName,
                strandCode = it.strandCode,
                strandName = it.strandName,
            )
        }

    private fun commitmentPayload(entity: LearningContractCommitmentEntity) = ContractCommitmentPayload(
        id = entity.clientId,
        party = entity.party,
        text = entity.text,
        isCompleted = entity.isCompleted,
        dueDate = entity.dueDate?.toEpochMilli(),
        notes = entity.notes,
        completionDate = entity.completionDate?.toEpochMilli(),
    )

    private fun resolveOwned(teacher: UserEntity, raw: String): LearningContractEntity? {
        val byClient = contractRepository.findByClientId(raw)
        if (byClient != null) {
            if (byClient.teacherId != teacher.id) throw forbidden("Not your learning contract")
            return byClient
        }
        val id = runCatching { UUID.fromString(raw) }.getOrNull() ?: return null
        val entity = contractRepository.findById(id).orElse(null) ?: return null
        if (entity.teacherId != teacher.id) throw forbidden("Not your learning contract")
        return entity
    }

    private fun requireOwned(teacher: UserEntity, raw: String): LearningContractEntity =
        resolveOwned(teacher, raw) ?: throw notFound("Learning contract not found")

    private fun resolveCommitment(contractId: UUID, raw: String): LearningContractCommitmentEntity? {
        commitmentRepository.findByContractIdAndClientId(contractId, raw)?.let { return it }
        val id = runCatching { UUID.fromString(raw) }.getOrNull() ?: return null
        val entity = commitmentRepository.findById(id).orElse(null) ?: return null
        return if (entity.contractId == contractId) entity else null
    }

    private fun parseCommitments(json: String?): List<ContractCommitmentPayload> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            mapper.readValue(json, Array<ContractCommitmentPayload>::class.java).toList()
        }.getOrDefault(emptyList())
    }

    private fun validateStatus(raw: String): String {
        val value = raw.trim().uppercase(Locale.ROOT).ifEmpty { "ACTIVE" }
        if (value !in STATUSES) throw invalidArgument("Unknown contract status: " + raw)
        return value
    }

    private fun validateCadence(raw: String): String {
        val value = raw.trim().uppercase(Locale.ROOT).ifEmpty { "WEEKLY" }
        if (value !in CADENCES) throw invalidArgument("Unknown review cadence: " + raw)
        return value
    }

    private fun canonicalTerm(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return ""
        val human = Regex("(?i)^term\\s*(\\d)(?:\\s+(\\d{4}))?$").find(value)
        if (human != null) return "TERM_" + human.groupValues[1]
        val legacy = Regex("(?i)^TERM_(\\d)$").find(value)
        if (legacy != null) return "TERM_" + legacy.groupValues[1]
        return value
    }

    private fun termLabel(term: String): String {
        val match = Regex("(?i)^TERM_(\\d)$").find(term.trim()) ?: return term
        return "Term " + match.groupValues[1]
    }

    private fun normalizeGrade(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return ""
        val digits = value.filter { it.isDigit() }.take(2)
        return if (digits.isNotEmpty()) "grade " + digits.toInt() else value.lowercase(Locale.ROOT)
    }

    private fun parseUuid(raw: String, field: String): UUID =
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw invalidArgument(field + " is not a valid identifier (expected a UUID)")

    private fun requireTeacher(user: UserEntity) {
        if (user.role != Role.TEACHER) throw forbidden("Teacher access only")
    }

    private fun forbidden(message: String) = ApiException(ApiErrorCode.FORBIDDEN, message)

    private companion object {
        const val TITLE_MAX = 200
        const val NOTES_MAX = 2000
        const val COMMITMENT_TEXT_MAX = 300
        const val MAX_BULK = 100
        val STATUSES = setOf("ACTIVE", "COMPLETED", "EXPIRED")
        val PARTIES = setOf("STUDENT", "PARENT", "TEACHER")
        val CADENCES = setOf("WEEKLY", "FORTNIGHTLY", "MONTHLY", "TERMLY")
    }
}
