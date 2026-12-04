package com.example.hoppie.features.home

import com.example.hoppie.core.utils.StorageFormatter
import com.example.hoppie.data.local.entities.ReceivedFileEntity

internal data class RecentFile(
    val name: String,
    val size: String,
    val filePath: String? = null,
    val sha256: String? = null,
    val entity: ReceivedFileEntity? = null
)

internal fun ReceivedFileEntity.toRecentFile(): RecentFile = RecentFile(
    name = fileName,
    size = StorageFormatter.formatBytes(fileSizeBytes),
    filePath = filePath,
    sha256 = sha256Hash,
    entity = this
)

internal val sampleRecentFiles = listOf(
    RecentFile("Lecture10.pdf", "12.8 MB"),
    RecentFile("Lecture10.docx", "12.8 MB"),
    RecentFile("Lecture10.png", "12.8 MB")
)
