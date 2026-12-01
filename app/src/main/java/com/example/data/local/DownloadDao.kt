package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DownloadEntity)

    @Query(
        "UPDATE downloads SET downloadedBytes = :downloadedBytes, totalBytes = :totalBytes, " +
            "speedBytesPerSec = :speedBytesPerSec, status = :status, activeThreads = :activeThreads " +
            "WHERE id = :id"
    )
    suspend fun updateProgress(
        id: String,
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        status: String,
        activeThreads: Int
    )

    @Query(
        "UPDATE downloads SET status = 'COMPLETED', localUri = :localUri, localFilePath = :localFilePath, " +
            "totalBytes = :totalBytes, downloadedBytes = :totalBytes, speedBytesPerSec = 0, " +
            "mimeType = :mimeType, fileName = :fileName, completedAt = :completedAt, errorMessage = NULL " +
            "WHERE id = :id"
    )
    suspend fun markCompleted(
        id: String,
        localUri: String?,
        localFilePath: String?,
        totalBytes: Long,
        mimeType: String,
        fileName: String,
        completedAt: Long
    )

    @Query(
        "UPDATE downloads SET status = :status, speedBytesPerSec = 0, errorMessage = :errorMessage WHERE id = :id"
    )
    suspend fun markStatus(id: String, status: String, errorMessage: String? = null)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'FAILED', 'CANCELED')")
    suspend fun clearTerminal()
}
