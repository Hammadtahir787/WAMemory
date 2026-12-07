package com.wamemory.app.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.wamemory.app.WAMemoryApplication
import com.wamemory.app.data.local.entity.ExtractedEntity
import com.wamemory.app.data.local.entity.MessageEmbeddingEntity
import com.wamemory.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Autonomous on-device AI worker that incrementally:
 * 1) Runs offline ML Kit OCR + image tagging + dHash/blur scoring on newly archived images (batch = 10).
 * 2) Generates compact Int8 quantized sentence embeddings for newly captured messages (batch = 100).
 * 3) Extracts structured Smart Vault entities (IBAN, payment IDs, phones, amounts, links, deadlines).
 */
class AiIndexingWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? WAMemoryApplication ?: return@withContext Result.failure()
        val settings = app.settingsRepository.settings.value
        val forceFull = inputData.getBoolean(KEY_FORCE_FULL, false)

        var imagesProcessed = 0
        var messagesEmbedded = 0
        var entitiesExtracted = 0
        val smartVaultDao = app.database.smartVaultDao()
        val extractor = app.smartVaultExtractor

        try {
            // 1. Offline Media OCR, Auto-Tagging & Perceptual Hash / Blur Scoring (batch = 10)
            if (settings.isAiMediaOcrEnabled) {
                val mediaDao = app.database.mediaDao()
                val analyzer = app.mediaIntelligenceAnalyzer
                val maxBatches = if (forceFull) 25 else 3

                repeat(maxBatches) {
                    val unanalyzed = mediaDao.getUnanalyzedImages(limit = IMAGE_BATCH_SIZE)
                    if (unanalyzed.isEmpty()) return@repeat
                    for (media in unanalyzed) {
                        val path = media.privateStoragePath ?: continue
                        val analysis = analyzer.analyzeImageFile(path, media.fileName)
                        val analyzedAt = System.currentTimeMillis()
                        mediaDao.updateAiAnalysis(
                            id = media.id,
                            ocrText = analysis.ocrText,
                            aiTags = analysis.aiTags,
                            perceptualHash = analysis.perceptualHash,
                            blurScore = analysis.blurScore,
                            analyzedAtMillis = analyzedAt
                        )
                        imagesProcessed++

                        if (settings.isAiSmartVaultEnabled && !analysis.ocrText.isNullOrBlank()) {
                            val convId = media.conversationId ?: media.associatedConversation ?: "media:${media.id}"
                            val extracted = extractor.extractFromText(
                                text = analysis.ocrText,
                                conversationId = convId,
                                sourceMediaId = media.id,
                                referenceTimeMillis = analyzedAt
                            )
                            if (extracted.isNotEmpty()) {
                                smartVaultDao.upsertAll(extracted)
                                entitiesExtracted += extracted.size
                            }
                        }
                    }
                }
            }

            // 2. Offline Int8 Quantized Message Embeddings + Smart Vault Message Extraction (batch = 100)
            if (settings.isAiSemanticSearchEnabled || settings.isAiSmartVaultEnabled) {
                val embeddingDao = app.database.embeddingDao()
                val embedder = app.textEmbeddingEngine
                val modelVer = embedder.modelVersion
                val maxBatches = if (forceFull) 30 else 3

                repeat(maxBatches) {
                    val pending = embeddingDao.getUnembeddedMessages(
                        modelVersion = modelVer,
                        limit = MESSAGE_BATCH_SIZE
                    )
                    if (pending.isEmpty()) return@repeat

                    val toUpsert = ArrayList<MessageEmbeddingEntity>(pending.size)
                    val vaultBatch = ArrayList<ExtractedEntity>()
                    val now = System.currentTimeMillis()

                    for (msg in pending) {
                        if (settings.isAiSemanticSearchEnabled) {
                            val richText = if (msg.isGroup) {
                                "${msg.conversationTitle} ${msg.senderName}: ${msg.messageText}"
                            } else {
                                "${msg.conversationTitle}: ${msg.messageText}"
                            }
                            val (quantizedBytes, quantScale) = embedder.embedQuantized(richText)
                            toUpsert.add(
                                MessageEmbeddingEntity(
                                    messageId = msg.id,
                                    conversationId = msg.conversationId,
                                    embeddingInt8 = quantizedBytes,
                                    quantScale = quantScale,
                                    modelVersion = modelVer,
                                    createdAtMillis = now
                                )
                            )
                        }

                        if (settings.isAiSmartVaultEnabled) {
                            val extracted = extractor.extractFromText(
                                text = msg.messageText,
                                conversationId = msg.conversationId,
                                sourceMessageId = msg.id,
                                referenceTimeMillis = msg.timestamp
                            )
                            if (extracted.isNotEmpty()) {
                                vaultBatch.addAll(extracted)
                            }
                        }
                    }

                    if (toUpsert.isNotEmpty()) {
                        embeddingDao.upsertAll(toUpsert)
                        messagesEmbedded += toUpsert.size
                    }
                    if (vaultBatch.isNotEmpty()) {
                        smartVaultDao.upsertAll(vaultBatch)
                        entitiesExtracted += vaultBatch.size
                    }
                }
            }

            if (imagesProcessed > 0 || messagesEmbedded > 0 || entitiesExtracted > 0) {
                AppLog.i(
                    TAG,
                    "AI indexing complete: images=$imagesProcessed, messages=$messagesEmbedded, vaultEntities=$entitiesExtracted"
                )
            }
            Result.success(
                workDataOf(
                    OUT_IMAGES_PROCESSED to imagesProcessed,
                    OUT_MESSAGES_EMBEDDED to messagesEmbedded,
                    OUT_ENTITIES_EXTRACTED to entitiesExtracted
                )
            )
        } catch (t: Throwable) {
            AppLog.e(TAG, "AiIndexingWorker failed", t)
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "AiIndexingWorker"
        private const val IMAGE_BATCH_SIZE = 10
        private const val MESSAGE_BATCH_SIZE = 100
        const val WORK_NAME_PERIODIC = "wamemory_ai_indexing_periodic"
        const val WORK_NAME_INCREMENTAL = "wamemory_ai_indexing_incremental"
        const val KEY_FORCE_FULL = "key_force_full"
        const val OUT_IMAGES_PROCESSED = "out_images_processed"
        const val OUT_MESSAGES_EMBEDDED = "out_messages_embedded"
        const val OUT_ENTITIES_EXTRACTED = "out_entities_extracted"

        fun enqueuePeriodic(context: Context, requiresCharging: Boolean = false) {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .setRequiresCharging(requiresCharging)
                .build()

            val request = PeriodicWorkRequestBuilder<AiIndexingWorker>(
                30, TimeUnit.MINUTES,
                10, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME_PERIODIC,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun enqueueIncremental(
            context: Context,
            delaySeconds: Long = 4L,
            forceFull: Boolean = false,
            requiresCharging: Boolean = false
        ) {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(!forceFull)
                .setRequiresCharging(requiresCharging && !forceFull)
                .build()

            val request = OneTimeWorkRequestBuilder<AiIndexingWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_FORCE_FULL to forceFull))
                .apply {
                    if (delaySeconds > 0L) {
                        setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                    }
                }
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                .build()

            val policy = if (forceFull) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_INCREMENTAL,
                policy,
                request
            )
        }
    }
}
