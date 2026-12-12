package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "reward_transactions",
    indices = [Index(value = ["requestId"], unique = true)]
)
data class RewardTransactionEntity(
    @PrimaryKey val transactionId: String,
    val requestId: String,
    val placementId: String,
    val grantedAtMillis: Long,
    val dateKey: String
)
