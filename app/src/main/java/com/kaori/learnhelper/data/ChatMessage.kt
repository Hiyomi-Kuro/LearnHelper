package com.kaori.learnhelper.data

data class ChatMessage(
    val role: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val branchId: String = "main",
    val modelConfigId: String? = null,
    val modelName: String? = null,
    val parentId: Long? = null,
    val dbId: Long = 0L
)
