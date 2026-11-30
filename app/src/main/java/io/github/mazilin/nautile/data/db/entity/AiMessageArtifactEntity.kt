package io.github.mazilin.nautile.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(
    tableName = "ai_message_artifacts",
    foreignKeys = [ForeignKey(
        entity = AiMessageEntity::class,
        parentColumns = ["id"],
        childColumns = ["assistant_message_id"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class AiMessageArtifactEntity(
    @PrimaryKey @ColumnInfo(name = "assistant_message_id") val assistantMessageId: Long,
    @ColumnInfo(name = "result_card") val resultCard: String?,
    @ColumnInfo(name = "schedule_draft") val scheduleDraft: String?,
    @ColumnInfo(name = "clear_card") val clearCard: Boolean,
    @ColumnInfo(name = "clear_draft") val clearDraft: Boolean,
)

data class AiMessageWithArtifact(
    @Embedded val message: AiMessageEntity,
    @Relation(parentColumn = "id", entityColumn = "assistant_message_id")
    val artifact: AiMessageArtifactEntity?,
)
