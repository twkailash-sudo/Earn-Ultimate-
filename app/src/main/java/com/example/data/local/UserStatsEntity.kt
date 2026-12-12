package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "user_stats")
data class UserStatsEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val adsToday: Int = 0,
    val totalAds: Int = 0,
    val rewards: Int = 0,
    val totalAdRequests: Int = 0,
    val dayStreak: Int = 1,
    val lastActiveDate: String = ""
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}
