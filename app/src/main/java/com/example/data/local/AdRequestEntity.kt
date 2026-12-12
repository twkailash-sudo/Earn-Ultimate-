package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "ad_requests")
data class AdRequestEntity(
    @PrimaryKey val requestId: String,
    val placementId: String,
    val adFormat: String,
    val status: String,
    val impressionRecorded: Boolean = false,
    val createdAtMillis: Long,
    val dateKey: String
) {
    companion object {
        const val STATUS_REQUESTED = "REQUESTED"
        const val STATUS_LOADED = "LOADED"
        const val STATUS_IMPRESSION_STARTED = "IMPRESSION_STARTED"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_SKIPPED = "SKIPPED"
        const val STATUS_FAILED = "FAILED"
    }
}
