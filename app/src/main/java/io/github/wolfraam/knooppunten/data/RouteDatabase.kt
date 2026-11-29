package io.github.wolfraam.knooppunten.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Een fietsroute: een naam en een geordende lijst knooppunt-id's.
 *
 * [autoMask] heeft per punt in [nodeIds] een `1` als het punt automatisch is ingevoegd
 * (kortste route tussen twee zelfgekozen punten) en anders een `0`. Bij routes van vóór
 * databaseversie 2 is het leeg: dan zijn alle punten zelfgekozen.
 *
 * [autoName] is waar zolang de gebruiker de naam niet zelf heeft gekozen: dan volgt de naam
 * de route (plaatsen bij start en einde, zie [RouteNames]).
 */
@Entity(tableName = "routes")
data class Route(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val nodeIds: List<Long> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "") val autoMask: String = "",
    @ColumnInfo(defaultValue = "0") val autoName: Boolean = false,
)

/** Eén punt van een route; [auto] als het automatisch is ingevoegd in plaats van zelf gekozen. */
data class RoutePoint(val id: Long, val auto: Boolean = false)

fun Route.points(): List<RoutePoint> = nodeIds.mapIndexed { i, id -> RoutePoint(id, autoMask.getOrNull(i) == '1') }

fun List<RoutePoint>.autoMask(): String = joinToString("") { if (it.auto) "1" else "0" }

class Converters {
    @TypeConverter
    fun fromIds(ids: List<Long>): String = ids.joinToString(",")

    @TypeConverter
    fun toIds(value: String): List<Long> =
        if (value.isEmpty()) emptyList() else value.split(',').map { it.toLong() }
}

@Dao
interface RouteDao {
    @Query("SELECT * FROM routes ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<Route>>

    @Query("SELECT * FROM routes WHERE id = :id")
    fun observe(id: Long): Flow<Route?>

    @Query("SELECT * FROM routes WHERE id = :id")
    suspend fun get(id: Long): Route?

    @Insert
    suspend fun insert(route: Route): Long

    /** Zelf gekozen naam: die verandert daarna niet meer mee met de route. */
    @Query("UPDATE routes SET name = :name, autoName = 0, updatedAt = :updatedAt WHERE id = :id")
    suspend fun rename(id: Long, name: String, updatedAt: Long = System.currentTimeMillis())

    /** Automatische naam; alleen als de gebruiker intussen niet zelf een naam heeft gekozen. */
    @Query("UPDATE routes SET name = :name WHERE id = :id AND autoName = 1")
    suspend fun setAutoName(id: Long, name: String)

    @Query("UPDATE routes SET nodeIds = :nodeIds, autoMask = :autoMask, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateNodes(id: Long, nodeIds: List<Long>, autoMask: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM routes WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [Route::class], version = 3, exportSchema = false)
@TypeConverters(Converters::class)
abstract class RouteDatabase : RoomDatabase() {
    abstract fun routeDao(): RouteDao

    companion object {
        fun create(context: Context): RouteDatabase =
            Room.databaseBuilder(context, RouteDatabase::class.java, "routes.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()

        /** Versie 2: per punt bijhouden of het automatisch is ingevoegd. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE routes ADD COLUMN autoMask TEXT NOT NULL DEFAULT ''")
            }
        }

        /** Versie 3: bijhouden of de naam automatisch is (zelf gekozen namen blijven staan). */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE routes ADD COLUMN autoName INTEGER NOT NULL DEFAULT 0")
                // Routes die nooit een eigen naam kregen, gaan voortaan ook automatisch.
                db.execSQL("UPDATE routes SET autoName = 1 WHERE name = 'Nieuwe route'")
            }
        }
    }
}
