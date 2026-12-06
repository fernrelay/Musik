package com.qingyin.a306player.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "music_trees")
data class MusicTreeEntity(
    @androidx.room.PrimaryKey val treeUri: String,
    val displayName: String,
    val addedAt: Long,
    val lastScanAt: Long? = null
)

@Entity(
    tableName = "local_tracks",
    indices = [Index(value = ["treeUri"]), Index(value = ["musicId"])]
)
data class LocalTrackEntity(
    @androidx.room.PrimaryKey val documentUri: String,
    val treeUri: String,
    val documentId: String,
    val relativePath: String,
    val fileName: String,
    val extension: String,
    val title: String,
    val artist: String,
    val album: String,
    val format: String,
    val sampleRate: Int?,
    val bitDepth: Int?,
    val channels: Int?,
    val bitrateKbps: Int?,
    val durationMs: Long?,
    val musicId: Long?,
    val lyricUri: String?,
    val sizeBytes: Long,
    val lastModified: Long,
    val scanGeneration: Long,
    val readable: Boolean,
    val errorMessage: String?
)

@Entity(tableName = "local_associations")
data class LocalAssociationEntity(
    @androidx.room.PrimaryKey val referenceKey: String,
    val musicId: Long?,
    val selectedDocumentUri: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long?,
    val variantHint: String,
    val correctedAt: Long
)

@Dao
interface MusicTreeDao {
    @Query("SELECT * FROM music_trees ORDER BY displayName COLLATE NOCASE")
    fun observeAll(): Flow<List<MusicTreeEntity>>

    @Query("SELECT * FROM music_trees ORDER BY displayName COLLATE NOCASE")
    suspend fun all(): List<MusicTreeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tree: MusicTreeEntity)

    @Query("UPDATE music_trees SET lastScanAt = :scanAt WHERE treeUri = :treeUri")
    suspend fun markScanned(treeUri: String, scanAt: Long)
}

@Entity(tableName = "library_order", foreignKeys = [androidx.room.ForeignKey(
    entity = LocalTrackEntity::class, parentColumns = ["documentUri"], childColumns = ["documentUri"],
    onDelete = androidx.room.ForeignKey.CASCADE,
)])
data class LibraryPosition(@androidx.room.PrimaryKey val documentUri: String, val position: Int)

data class RankedUri(val documentUri: String, val position: Int?)

private const val ORDERED_TRACKS = " FROM local_tracks t LEFT JOIN library_order o " +
    "ON o.documentUri = t.documentUri ORDER BY o.position IS NULL, o.position, " +
    "t.title COLLATE NOCASE, t.artist COLLATE NOCASE, t.documentUri"

@Dao
interface LocalTrackDao {
    @Query("SELECT documentUri, title, artist, album, durationMs FROM local_tracks WHERE readable = 1 AND (:query = '' OR instr(lower(title), lower(:query)) > 0 OR instr(lower(artist), lower(:query)) > 0 OR instr(lower(album), lower(:query)) > 0) ORDER BY title COLLATE NOCASE, artist COLLATE NOCASE, documentUri LIMIT :limit OFFSET :offset")
    suspend fun aiPage(query: String, offset: Int, limit: Int): List<AiCatalogRow>

    @Query("SELECT COUNT(*) FROM local_tracks WHERE readable = 1 AND (:query = '' OR instr(lower(title), lower(:query)) > 0 OR instr(lower(artist), lower(:query)) > 0 OR instr(lower(album), lower(:query)) > 0)")
    suspend fun aiCount(query: String): Int

    @Query("SELECT artist FROM local_tracks WHERE readable = 1 AND artist != '' GROUP BY artist ORDER BY COUNT(*) DESC, artist LIMIT 30")
    suspend fun aiArtists(): List<String>

    @Query("SELECT t.*" + ORDERED_TRACKS)
    fun observeAll(): Flow<List<LocalTrackEntity>>

    @Query("SELECT * FROM local_tracks")
    suspend fun all(): List<LocalTrackEntity>

    @Query("SELECT COUNT(*) FROM local_tracks")
    suspend fun count(): Int

    @Query("SELECT * FROM local_tracks WHERE documentUri = :documentUri LIMIT 1")
    suspend fun find(documentUri: String): LocalTrackEntity?

    // Update in place so a metadata refresh preserves the FK-linked library position.
    @androidx.room.Upsert
    suspend fun upsertAll(tracks: List<LocalTrackEntity>)

    @Query("SELECT t.documentUri, o.position" + ORDERED_TRACKS)
    suspend fun rankedUris(): List<RankedUri>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePositions(rows: List<LibraryPosition>)

    @androidx.room.Transaction
    suspend fun moveWithin(visible: Set<String>, source: String, target: String) {
        val rows = rankedUris()
        val subset = rows.map { it.documentUri }.filter { it in visible }.toMutableList()
        val from = subset.indexOf(source)
        val to = subset.indexOf(target)
        if (from < 0 || to < 0 || from == to) return
        subset.add(to, subset.removeAt(from))
        val reordered = subset.iterator()
        val ranks = rows.associate { it.documentUri to it.position }
        val changes = rows.mapIndexedNotNull { index, row ->
            val uri = if (row.documentUri in visible) reordered.next() else row.documentUri
            if (ranks[uri] == index) null else LibraryPosition(uri, index)
        }
        savePositions(changes)
    }

    @Query("DELETE FROM local_tracks WHERE documentUri IN (:uris)")
    suspend fun removeAllFromLibrary(uris: List<String>)

    @Query("DELETE FROM local_tracks WHERE documentUri = :uri")
    suspend fun removeFromLibrary(uri: String): Int

    @Query("DELETE FROM local_tracks WHERE treeUri = :treeUri AND scanGeneration != :generation")
    suspend fun deleteNotInGeneration(treeUri: String, generation: Long)
}

data class AiCatalogRow(val documentUri: String, val title: String, val artist: String, val album: String, val durationMs: Long?)

@Dao
interface LocalAssociationDao {
    @Query("SELECT * FROM local_associations WHERE referenceKey = :referenceKey LIMIT 1")
    suspend fun find(referenceKey: String): LocalAssociationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(association: LocalAssociationEntity)

    @Query("DELETE FROM local_associations WHERE referenceKey = :referenceKey")
    suspend fun delete(referenceKey: String)
}

@Database(entities = [MusicTreeEntity::class, LocalTrackEntity::class, LocalAssociationEntity::class, LibraryPosition::class], version = 3, exportSchema = false)
abstract class MusicLibraryDatabase : RoomDatabase() {
    abstract fun musicTreeDao(): MusicTreeDao
    abstract fun localTrackDao(): LocalTrackDao
    abstract fun localAssociationDao(): LocalAssociationDao

    companion object {
        @Volatile private var instance: MusicLibraryDatabase? = null

        fun get(context: android.content.Context): MusicLibraryDatabase =
            instance ?: synchronized(this) {
                instance ?: androidx.room.Room.databaseBuilder(
                    context.applicationContext,
                    MusicLibraryDatabase::class.java,
                    "qingyin-library.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
            }

        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(database: androidx.sqlite.db.SupportSQLiteDatabase) {
                database.execSQL("CREATE TABLE library_order (documentUri TEXT NOT NULL PRIMARY KEY, " +
                    "position INTEGER NOT NULL, FOREIGN KEY(documentUri) REFERENCES local_tracks(documentUri) ON DELETE CASCADE)")
            }
        }

        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(database: androidx.sqlite.db.SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS local_associations (" +
                        "referenceKey TEXT NOT NULL, " +
                        "musicId INTEGER, " +
                        "selectedDocumentUri TEXT NOT NULL, " +
                        "title TEXT NOT NULL, " +
                        "artist TEXT NOT NULL, " +
                        "album TEXT NOT NULL, " +
                        "durationMs INTEGER, " +
                        "variantHint TEXT NOT NULL, " +
                        "correctedAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(referenceKey))"
                )
            }
        }
    }
}
