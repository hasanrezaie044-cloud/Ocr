package ir.atieh.formocr.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface FormDao {

    @Insert
    suspend fun insertRecord(record: Record): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCells(cells: List<Cell>)

    @Transaction
    suspend fun save(record: Record, cells: List<Cell>): Long {
        val id = insertRecord(record)
        insertCells(cells.map { it.copy(recordId = id) })
        return id
    }

    @Query("SELECT * FROM records ORDER BY capturedAt DESC")
    fun observeAll(): Flow<List<Record>>

    @Query("SELECT * FROM records WHERE id = :id")
    suspend fun record(id: Long): Record?

    @Query("SELECT * FROM cells WHERE recordId = :id ORDER BY rowIndex, columnKey")
    suspend fun cells(id: Long): List<Cell>

    @Query("SELECT * FROM cells WHERE recordId = :id ORDER BY rowIndex, columnKey")
    fun observeCells(id: Long): Flow<List<Cell>>

    @Query(
        """SELECT DISTINCT r.* FROM records r JOIN cells c ON c.recordId = r.id
           WHERE c.rawText LIKE '%' || :q || '%'
              OR c.normalizedText LIKE '%' || :q || '%'
              OR IFNULL(c.correctedText,'') LIKE '%' || :q || '%'
              OR IFNULL(r.account,'') LIKE '%' || :q || '%'
              OR IFNULL(r.monthKey,'') LIKE '%' || :q || '%'
           ORDER BY r.capturedAt DESC"""
    )
    suspend fun search(q: String): List<Record>

    @Query("UPDATE cells SET correctedText = :value, correctedAt = :at WHERE id = :cellId")
    suspend fun correct(cellId: Long, value: String?, at: Long)

    @Query("UPDATE records SET corrections = :json WHERE id = :id")
    suspend fun updateCorrections(id: Long, json: String)

    @Query("DELETE FROM records WHERE id = :id")
    suspend fun deleteRecord(id: Long)

    @Query("SELECT COUNT(*) FROM records")
    suspend fun count(): Int

    @Query("SELECT * FROM records")
    suspend fun allRecords(): List<Record>

    @Query("SELECT * FROM cells WHERE recordId = :id ORDER BY rowIndex, columnKey")
    suspend fun cellsSync(id: Long): List<Cell>
}
