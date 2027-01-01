package com.todoapp.android.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface TodoDao {
    @Query("SELECT * FROM projects ORDER BY isInbox DESC, sortOrder ASC, id ASC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM labels ORDER BY name ASC")
    fun observeLabels(): Flow<List<LabelEntity>>

    @Query("SELECT * FROM tasks ORDER BY completed ASC, sortOrder ASC, id ASC")
    fun observeTasks(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM pending_ops ORDER BY opId ASC")
    suspend fun getPendingOps(): List<PendingOpEntity>

    @Query("SELECT COUNT(*) FROM pending_ops")
    fun observePendingCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProjects(items: List<ProjectEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLabels(items: List<LabelEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTasks(items: List<TaskEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTask(item: TaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(item: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteProject(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLabel(item: LabelEntity)

    @Query("DELETE FROM labels WHERE id = :id")
    suspend fun deleteLabel(id: Long)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTask(id: Long)

    @Query("DELETE FROM pending_ops WHERE localTaskId = :localId")
    suspend fun removeOpsForLocalTask(localId: Long)

    @Query("UPDATE pending_ops SET bodyJson = :bodyJson WHERE localTaskId = :localId AND method = 'POST'")
    suspend fun updatePendingCreatePayload(localId: Long, bodyJson: String)

    @Query("UPDATE pending_ops SET origin = 'quarantined:403' WHERE opId = :opId")
    suspend fun quarantineOp(opId: Long)

    @Query("DELETE FROM projects")
    suspend fun clearProjects()

    @Query("DELETE FROM labels")
    suspend fun clearLabels()

    @Query("DELETE FROM tasks")
    suspend fun clearTasks()

    @Insert
    suspend fun enqueueOp(op: PendingOpEntity)

    @Query("DELETE FROM pending_ops WHERE opId = :opId")
    suspend fun removeOp(opId: Long)

    @Transaction
    suspend fun replaceSnapshot(
        projects: List<ProjectEntity>,
        labels: List<LabelEntity>,
        tasks: List<TaskEntity>,
    ) {
        clearProjects()
        clearLabels()
        clearTasks()
        upsertProjects(projects)
        upsertLabels(labels)
        upsertTasks(tasks)
    }
}
