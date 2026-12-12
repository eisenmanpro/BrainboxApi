package com.afrithecus.brainbox.api.contract.repository

import com.afrithecus.brainbox.api.contract.entity.LearningContractFocusAreaEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface LearningContractFocusAreaRepository : JpaRepository<LearningContractFocusAreaEntity, UUID> {

    fun findAllByContractIdOrderBySortOrderAsc(contractId: UUID): List<LearningContractFocusAreaEntity>
}
