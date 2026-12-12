package com.afrithecus.brainbox.api.contract.web

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.contract.LearningContractExportService
import com.afrithecus.brainbox.api.contract.LearningContractService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Teacher learning contracts (doc 04 section 11). */
@RestController
@RequestMapping("/teacher/learning-contracts")
class LearningContractController(
    private val service: LearningContractService,
    private val exportService: LearningContractExportService,
    private val userRepository: UserRepository,
) {
    private fun teacher(current: CurrentUser) =
        userRepository.findById(current.userId).orElseThrow { notFound("User not found") }

    @GetMapping
    fun list(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam(required = false) teacherId: String?,
        @RequestParam(required = false) classId: String?,
        @RequestParam(required = false) gradeLevel: String?,
        @RequestParam(required = false) term: String?,
        @RequestParam(required = false) subject: String?,
        @RequestParam(required = false) strand: String?,
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) q: String?,
    ): List<LearningContractPayload> = service.list(
        teacher = teacher(currentUser),
        classIdRaw = classId,
        gradeLevel = gradeLevel,
        termRaw = term,
        subject = subject,
        strand = strand,
        statusRaw = status,
        query = q,
    )

    @GetMapping("/templates")
    fun templates(): List<ContractTemplatePayload> = service.templates()

    @GetMapping("/class/{classId}/analytics")
    fun classAnalytics(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable classId: String,
        @RequestParam(required = false) term: String?,
    ): ClassContractAnalyticsPayload = service.classAnalytics(teacher(currentUser), classId, term)

    @GetMapping("/{contractId}")
    fun get(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contractId: String,
    ): LearningContractPayload = service.get(teacher(currentUser), contractId)

    @GetMapping("/{contractId}/analytics")
    fun analytics(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contractId: String,
    ): ContractAnalyticsPayload = service.analytics(teacher(currentUser), contractId)

    @GetMapping("/{contractId}/export")
    fun export(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contractId: String,
        @RequestParam(defaultValue = "pdf") format: String,
    ): ResponseEntity<ByteArray> {
        val analytics = service.analytics(teacher(currentUser), contractId)
        val wanted = format.trim().lowercase()
        if (wanted != "pdf" && wanted != "csv") throw invalidArgument("format must be pdf or csv")
        val body = if (wanted == "csv") {
            val csv = exportService.csv(analytics)
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + csv.toByteArray(Charsets.UTF_8)
        } else {
            exportService.pdf(analytics)
        }
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + exportService.fileName(analytics, wanted) + "\"")
            .contentType(
                if (wanted == "csv") MediaType.parseMediaType("text/csv; charset=utf-8") else MediaType.APPLICATION_PDF,
            )
            .body(body)
    }

    @PostMapping
    fun create(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestBody contract: LearningContractPayload,
    ): LearningContractPayload = service.create(teacher(currentUser), contract)

    @PostMapping("/bulk")
    fun bulkCreate(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestBody request: BulkCreateLearningContractsRequest,
    ): BulkCreateLearningContractsResult = service.bulkCreate(teacher(currentUser), request)

    @PutMapping("/{contractId}")
    fun update(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contractId: String,
        @RequestBody contract: LearningContractPayload,
    ): LearningContractPayload = service.update(teacher(currentUser), contractId, contract)

    @DeleteMapping("/{contractId}")
    fun delete(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contractId: String,
    ): ResponseEntity<Void> {
        service.delete(teacher(currentUser), contractId)
        return ResponseEntity.noContent().build()
    }

    @PatchMapping("/{contractId}/commitment/{commitmentId}")
    fun updateCommitment(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contractId: String,
        @PathVariable commitmentId: String,
        @RequestParam isCompleted: Boolean,
        @RequestParam(required = false) notes: String?,
    ): LearningContractPayload =
        service.updateCommitment(teacher(currentUser), contractId, commitmentId, isCompleted, notes)

    @PostMapping("/{contractId}/remind")
    fun remind(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contractId: String,
        @RequestParam party: String,
    ): ResponseEntity<Void> {
        service.remind(teacher(currentUser), contractId, party)
        return ResponseEntity.noContent().build()
    }
}
