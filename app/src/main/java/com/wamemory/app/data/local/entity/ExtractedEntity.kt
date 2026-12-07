package com.wamemory.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Smart Vault structured entity extracted 100% offline from archived messages or image OCR.
 */
@Entity(
    tableName = "extracted_entities",
    foreignKeys = [
        ForeignKey(
            entity = NotificationMessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceMessageId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = MediaFileEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceMediaId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["entityType"]),
        Index(value = ["conversationId"]),
        Index(value = ["sourceMessageId"]),
        Index(value = ["sourceMediaId"]),
        Index(value = ["eventTimestampMillis"]),
        Index(value = ["entityType", "normalizedValue", "conversationId"], unique = true)
    ]
)
data class ExtractedEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val entityType: String,
    val rawValue: String,
    val normalizedValue: String,
    val contextSnippet: String,
    val conversationId: String,
    val sourceMessageId: Long? = null,
    val sourceMediaId: Long? = null,
    val eventTimestampMillis: Long? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    companion object {
        const val TYPE_IBAN = "IBAN"
        const val TYPE_PAYMENT_ID = "PAYMENT_ID"
        const val TYPE_PHONE = "PHONE"
        const val TYPE_URL = "URL"
        const val TYPE_AMOUNT = "AMOUNT"
        const val TYPE_DEADLINE = "DEADLINE"
        const val TYPE_OTP_CODE = "OTP_CODE"
        const val TYPE_EMAIL = "EMAIL"
    }
}
