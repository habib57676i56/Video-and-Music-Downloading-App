package com.example.data.repository

import com.example.data.local.DownloadDao
import com.example.data.local.DownloadEntity
import kotlinx.coroutines.flow.Flow

class DownloadRepository(private val downloadDao: DownloadDao) {
    val allDownloads: Flow<List<DownloadEntity>> = downloadDao.observeAll()

    suspend fun getById(id: String): DownloadEntity? = downloadDao.getById(id)

    suspend fun upsert(entity: DownloadEntity) = downloadDao.upsert(entity)

    suspend fun updateProgress(
        id: String,
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        status: String,
        activeThreads: Int
    ) = downloadDao.updateProgress(
        id = id,
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes,
        speedBytesPerSec = speedBytesPerSec,
        status = status,
        activeThreads = activeThreads
    )

    suspend fun markCompleted(
        id: String,
        localUri: String?,
        localFilePath: String?,
        totalBytes: Long,
        mimeType: String,
        fileName: String,
        completedAt: Long
    ) = downloadDao.markCompleted(
        id = id,
        localUri = localUri,
        localFilePath = localFilePath,
        totalBytes = totalBytes,
        mimeType = mimeType,
        fileName = fileName,
        completedAt = completedAt
    )

    suspend fun markStatus(id: String, status: String, errorMessage: String? = null) =
        downloadDao.markStatus(id, status, errorMessage)

    suspend fun deleteById(id: String) = downloadDao.deleteById(id)

    suspend fun clearTerminal() = downloadDao.clearTerminal()
}
