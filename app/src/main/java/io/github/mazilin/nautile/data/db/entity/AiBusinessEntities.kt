package io.github.mazilin.nautile.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "ai_write_plans",
    foreignKeys = [ForeignKey(
        entity = AiMessageEntity::class,
        parentColumns = ["id"],
        childColumns = ["assistant_message_id"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class AiWritePlanEntity(
    @PrimaryKey @ColumnInfo(name = "assistant_message_id") val assistantMessageId: Long,
    val payload: String,
)

@Entity(
    tableName = "ai_write_receipts",
    foreignKeys = [ForeignKey(
        entity = AiMessageEntity::class,
        parentColumns = ["id"],
        childColumns = ["assistant_message_id"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["assistant_message_id", "operation_index"], unique = true)],
)
data class AiWriteReceiptEntity(
    @PrimaryKey @ColumnInfo(name = "operation_id") val operationId: String,
    @ColumnInfo(name = "assistant_message_id") val assistantMessageId: Long,
    @ColumnInfo(name = "operation_index") val operationIndex: Int,
    val saved: Boolean,
    val message: String,
)

@Entity(tableName = "ai_write_exemptions", primaryKeys = ["domain", "action"])
data class AiWriteExemptionEntity(val domain: String, val action: String)
