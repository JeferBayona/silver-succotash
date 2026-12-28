package dev.elevate.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import dev.elevate.*
import dev.elevate.calibration.Calibration
import dev.elevate.measurement.Endpoint
import dev.elevate.measurement.Result
import dev.elevate.measurement.Totals
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

val codec = Json { encodeDefaults = true; ignoreUnknownKeys = true }
private val Context.preferences by preferencesDataStore("elevate")
class Preferences(private val context: Context) {
    private val key = stringPreferencesKey("options")
    val flow = context.preferences.data.map {
        it[key]?.let { value -> runCatching { codec.decodeFromString<Settings>(value) }.getOrNull() } ?: Settings()
    }
    suspend fun set(settings: Settings) { context.preferences.edit { it[key] = codec.encodeToString(settings) } }
}

@Serializable
data class Summary(
    val settings: Settings, val sensors: String, val calibration: Calibration?,
    val a: Endpoint? = null, val results: List<Result> = emptyList(), val totals: Totals = Totals(),
    val end: Frame? = null, val tracking: Boolean = false, val saved: Boolean = false
)
@Serializable
@Entity
data class Session(@PrimaryKey val id: String, val utc: Long, val title: String, val notes: String, val content: String) {
    fun summary() = codec.decodeFromString<Summary>(content)
}
@Entity(primaryKeys = ["sessionId","sequence"],
    foreignKeys = [ForeignKey(entity = Session::class, parentColumns = ["id"],
        childColumns = ["sessionId"],onDelete = ForeignKey.CASCADE)])
data class Batch(val sessionId: String, val sequence: Int, val block: ByteArray)
@Entity
data class Reference(@PrimaryKey val utc: Long, val content: String, val active: Boolean) {
    fun value() = codec.decodeFromString<Calibration>(content)
}
@Serializable
data class Payload(val frames: List<Frame>, val raw: List<Raw>, val fixes: List<Fix>) {
    fun compress(): ByteArray = ByteArrayOutputStream().also { stream ->
        GZIPOutputStream(stream).bufferedWriter().use { it.write(codec.encodeToString(this)) }
    }.toByteArray()
}
fun Batch.read(): Payload = GZIPInputStream(block.inputStream()).bufferedReader().use {
    codec.decodeFromString(it.readText())
}

@Dao
abstract class Records {
    @Query("SELECT * FROM Session ORDER BY utc DESC") abstract fun sessions(): Flow<List<Session>>
    @Query("SELECT * FROM Reference ORDER BY utc DESC") abstract fun references(): Flow<List<Reference>>
    @Insert abstract suspend fun insert(session: Session)
    @Insert abstract suspend fun insert(batch: Batch)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun insert(reference: Reference)
    @Query("UPDATE Reference SET active=0") abstract suspend fun clearCalibration()
    @Query("DELETE FROM Reference WHERE utc=:time") abstract suspend fun deleteReference(time: Long)
    @Transaction open suspend fun calibrate(c: Reference) {
        clearCalibration()
        insert(c)
    }
    @Query("UPDATE Session SET content=:content WHERE id=:id") abstract suspend fun update(id: String, content: String)
    @Transaction open suspend fun append(batch: Batch, content: String) {
        insert(batch)
        update(batch.sessionId, content)
    }
    @Query("UPDATE Session SET title=:title, notes=:notes WHERE id=:id")
    abstract suspend fun edit(id: String,title: String,notes: String)
    @Query("DELETE FROM Session WHERE id=:id") abstract suspend fun delete(id: String)
    @Query("SELECT COUNT(*) FROM Batch WHERE sessionId=:id") abstract suspend fun count(id: String): Int
    @Query("SELECT * FROM Batch WHERE sessionId=:id AND sequence=:index")
    abstract suspend fun batch(id: String,index: Int): Batch?
    suspend fun trace(id: String): List<Frame> {
        val count = count(id)
        val stride = maxOf(1,count/240)
        val samples = mutableListOf<Frame>()
        for (i in 0 until count step stride) {
            val frames = batch(id,i)?.read()?.frames.orEmpty()
            val step = maxOf(1,frames.size / maxOf(1,1500/maxOf(1,count)))
            samples += frames.filterIndexed { j,_ -> j%step == 0 }
        }
        return samples
    }
}
@Database(entities = [Session::class, Batch::class, Reference::class],version = 1)
abstract class Store : RoomDatabase() {
    abstract fun records(): Records
    companion object {
        fun open(context: Context) = Room.databaseBuilder(context,Store::class.java,"elevate.db").build()
    }
}
