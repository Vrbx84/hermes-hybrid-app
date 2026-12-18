package com.alam.hermeshybrid.memory

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String,
    val content: String,
    val tags: String = "",
    val timestamp: Long = System.currentTimeMillis()
)
