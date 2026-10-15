package com.example.foodledger.data

data class RecurringRule(
    val id: Long = System.currentTimeMillis(),
    val title: String,
    val amount: Double,
    val transactionType: String,
    val primaryCategory: String,
    val secondaryCategory: String,
    val schedule: String,
    val dayOfMonth: Int = 1,
    val enabled: Boolean = true,
    val lastProcessedDate: String
)
