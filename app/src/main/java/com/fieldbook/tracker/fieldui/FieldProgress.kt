package com.fieldbook.tracker.fieldui

import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.fieldbook.tracker.database.Migrator.Observation
import com.fieldbook.tracker.database.Migrator.ObservationUnit
import com.fieldbook.tracker.database.Migrator.ObservationVariable
import com.fieldbook.tracker.database.Migrator.Study

/**
 * Counts, with a single query, how many of the given traits each entry of a field already has.
 * Used by the entry progress line of the collect screen and by the field map.
 */
object FieldProgress {

    private const val TAG = "FieldProgress"

    /**
     * @return unique id of the entry -> number of distinct traits among [traitIds] with a non
     * empty value. Entries without any data are absent from the map.
     */
    fun observedTraitsByUnit(
        db: SQLiteDatabase,
        studyId: String,
        traitIds: Collection<String>
    ): Map<String, Int> {

        if (traitIds.isEmpty()) return emptyMap()

        val placeholders = traitIds.joinToString(",") { "?" }
        val sql = """
            SELECT ${ObservationUnit.FK}, COUNT(DISTINCT ${ObservationVariable.FK})
            FROM ${Observation.tableName}
            WHERE ${Study.FK} = ?
              AND ${ObservationVariable.FK} IN ($placeholders)
              AND value IS NOT NULL AND TRIM(value) <> ''
            GROUP BY ${ObservationUnit.FK}
        """.trimIndent()

        val counts = HashMap<String, Int>()
        try {
            db.rawQuery(sql, arrayOf(studyId) + traitIds.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { counts[it] = cursor.getInt(1) }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to count observations", e)
        }
        return counts
    }

    /** Number of entries that have every one of the [traitIds]. */
    fun completeEntries(db: SQLiteDatabase, studyId: String, traitIds: Collection<String>): Int {
        if (traitIds.isEmpty()) return 0
        val distinct = traitIds.toSet()
        return observedTraitsByUnit(db, studyId, distinct).values.count { it >= distinct.size }
    }
}
