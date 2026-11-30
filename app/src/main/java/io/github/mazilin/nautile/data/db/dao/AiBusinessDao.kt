package io.github.mazilin.nautile.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import io.github.mazilin.nautile.data.db.entity.AiWriteExemptionEntity
import io.github.mazilin.nautile.data.db.entity.AiWritePlanEntity
import io.github.mazilin.nautile.data.db.entity.AiWriteReceiptEntity

@Dao
interface AiBusinessDao {
    @Query("SELECT EXISTS(SELECT 1 FROM ai_messages WHERE id = :id AND role = 'ASSISTANT')")
    suspend fun hasAssistantMessage(id: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlan(plan: AiWritePlanEntity): Long

    @Query("SELECT * FROM ai_write_plans WHERE assistant_message_id = :id")
    suspend fun plan(id: Long): AiWritePlanEntity?

    @Insert
    suspend fun insertReceipt(receipt: AiWriteReceiptEntity)

    @Query("SELECT * FROM ai_write_receipts WHERE operation_id = :id")
    suspend fun receipt(id: String): AiWriteReceiptEntity?

    @Query("SELECT * FROM ai_write_receipts WHERE assistant_message_id = :id ORDER BY operation_index")
    suspend fun receipts(id: Long): List<AiWriteReceiptEntity>

    @Query("SELECT * FROM ai_write_exemptions")
    suspend fun exemptions(): List<AiWriteExemptionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun exempt(rows: List<AiWriteExemptionEntity>)

    @Query("DELETE FROM ai_write_exemptions WHERE domain = :domain AND action = :action")
    suspend fun revoke(domain: String, action: String)
}
