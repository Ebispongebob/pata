package com.pata.android.feature.tasks

import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.DayPlan
import com.pata.android.core.model.DeleteTaskResult
import com.pata.android.core.model.Task
import com.pata.android.core.model.VaultException
import java.time.LocalDate

open class MutableVaultEngine(
    private val delegate: VaultEngine
) : VaultEngine by delegate {
    var failDayPlanUpdates: Boolean = false
    var conflictOnTaskUpdate: Boolean = false
    var failedCleanupDates: Map<LocalDate, String> = emptyMap()

    override suspend fun updateDayPlanTaskIds(date: LocalDate, taskIds: List<String>): Result<DayPlan> {
        if (failDayPlanUpdates) {
            return Result.failure(VaultException.FileConflict("plans/$date.md"))
        }
        return delegate.updateDayPlanTaskIds(date, taskIds)
    }

    override suspend fun updateTask(
        taskId: String,
        title: String,
        description: String,
        due: LocalDate?,
        tags: List<String>,
        noteIds: List<String>,
        noteRefs: Map<String, String>
    ): Result<Task> {
        if (conflictOnTaskUpdate) {
            return Result.failure(VaultException.FileConflict("tasks/$taskId.md"))
        }
        return delegate.updateTask(taskId, title, description, due, tags, noteIds, noteRefs)
    }

    override suspend fun deleteTask(taskId: String): Result<DeleteTaskResult> {
        val result = delegate.deleteTask(taskId)
        return result.fold(
            onSuccess = { Result.success(it.copy(failedPlanCleanups = failedCleanupDates)) },
            onFailure = { result }
        )
    }
}
