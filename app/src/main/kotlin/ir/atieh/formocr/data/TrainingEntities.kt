package ir.atieh.formocr.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import ir.atieh.formocr.pipeline.training.SampleCategory
import ir.atieh.formocr.pipeline.training.TrainingSample
import kotlinx.coroutines.flow.Flow

/**
 * One collected training example: a crop plus the transcript a human confirmed.
 *
 * The pair is the unit of training data, and the three fields that make the
 * dataset trustworthy are all here:
 *
 *  * [verified] — the transcript was read back by a person, not inferred;
 *  * [groupId] — which document it came from, so the split can keep one page on
 *    one side of the experiment;
 *  * [contentHash] — the bytes of the crop, so the same region saved twice is
 *    recognised as the same example.
 *
 * Nothing here trains anything by itself.  Training is a separate, explicit step
 * that reads verified samples through the dataset builder.
 */
@Entity(
    tableName = "training_samples",
    indices = [Index("groupId"), Index("category"), Index("verified"), Index("createdAt")]
)
data class TrainingSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Ground truth exactly as the human typed it. */
    val text: String,
    /** [SampleCategory.key] */
    val category: String,
    /** Document/session identity; the train/test split keys on this. */
    val groupId: String,
    /** Path relative to filesDir, or null if the crop could not be stored. */
    val imagePath: String?,
    val verified: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val contentHash: String = "",
    /** Free-form Persian note from the collector. */
    val note: String? = null,
    /** Where it came from: cell | camera | gallery | import */
    val source: String = "cell"
) {
    fun toSample(): TrainingSample = TrainingSample(
        id = id,
        text = text,
        category = SampleCategory.of(category),
        groupId = groupId,
        imagePath = imagePath,
        verified = verified,
        createdAt = createdAt,
        contentHash = contentHash
    )

    companion object {
        fun fromSample(s: TrainingSample, note: String? = null, source: String = "cell") =
            TrainingSampleEntity(
                id = s.id,
                text = s.text,
                category = s.category.key,
                groupId = s.groupId,
                imagePath = s.imagePath,
                verified = s.verified,
                createdAt = s.createdAt,
                contentHash = s.contentHash,
                note = note,
                source = source
            )
    }
}

@Dao
interface TrainingDao {

    @Insert
    suspend fun insert(sample: TrainingSampleEntity): Long

    @Update
    suspend fun update(sample: TrainingSampleEntity)

    @Query("DELETE FROM training_samples WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM training_samples ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<TrainingSampleEntity>>

    @Query("SELECT * FROM training_samples ORDER BY createdAt DESC")
    suspend fun all(): List<TrainingSampleEntity>

    @Query("SELECT * FROM training_samples WHERE id = :id")
    suspend fun byId(id: Long): TrainingSampleEntity?

    @Query(
        """SELECT * FROM training_samples
           WHERE text LIKE '%' || :q || '%'
              OR IFNULL(note,'') LIKE '%' || :q || '%'
              OR groupId LIKE '%' || :q || '%'
           ORDER BY createdAt DESC"""
    )
    suspend fun search(q: String): List<TrainingSampleEntity>

    @Query("SELECT COUNT(*) FROM training_samples WHERE verified = 1")
    suspend fun verifiedCount(): Int

    @Query("SELECT COUNT(*) FROM training_samples")
    suspend fun totalCount(): Int

    @Query("UPDATE training_samples SET text = :text, verified = :verified WHERE id = :id")
    suspend fun setText(id: Long, text: String, verified: Boolean)

    @Query("UPDATE training_samples SET verified = :verified WHERE id = :id")
    suspend fun setVerified(id: Long, verified: Boolean)

    @Query("SELECT DISTINCT groupId FROM training_samples")
    suspend fun groups(): List<String>
}
