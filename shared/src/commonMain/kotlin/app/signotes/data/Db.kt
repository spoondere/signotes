package app.signotes.data

import androidx.room3.ColumnInfo
import androidx.room3.ConstructedBy
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/*
 * Schema v1 (milestone 1). Matches "Signotes Database Architecture" section 1.
 * Ink is NOT stored here: strokes live in chunk files, and the chunks table points to them.
 * Deletes are tombstones (deleted = 1) so they can sync to other devices later.
 */

@kotlinx.serialization.Serializable
@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sortOrder: Int = 0,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "notebooks", indices = [Index("code")])
data class NotebookEntity(
    @PrimaryKey val id: String,
    /** Two letters or digits, unique, editable, never XX. */
    val code: String,
    val name: String,
    val subheading: String = "",
    val description: String = "",
    /** Hex colour, e.g. "#F15A24". */
    val colour: String,
    val isPrivate: Boolean = false,
    val folderId: String? = null,
    val mapX: Float? = null,
    val mapY: Float? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
    /** On the shelf: archived, off the map and the tree until it's taken back out. (Schema v2.) */
    @ColumnInfo(defaultValue = "0")
    val shelved: Boolean = false,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "page_groups", indices = [Index("notebookId")])
data class GroupEntity(
    @PrimaryKey val id: String,
    val notebookId: String?,
    val name: String,
    val colour: String,
    val sortOrder: Int = 0,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "pages", indices = [Index("notebookId"), Index("updatedAt")])
data class PageEntity(
    @PrimaryKey val id: String,
    val title: String = "",
    val subheading: String = "",
    /** JSON list of tags. */
    val tags: String = "[]",
    /** Null = loose page (ID prefix XX). */
    val notebookId: String? = null,
    /** Folder for loose pages only. */
    val folderId: String? = null,
    val groupId: String? = null,
    val isPrivate: Boolean = false,
    /** The user-set date header. Drives the YYMMDD part of the page ID. */
    val pageDate: Long,
    /** dots / grid / lines / clear */
    val paper: String = "dots",
    val createdAt: Long,
    val updatedAt: Long,
    val mapX: Float? = null,
    val mapY: Float? = null,
    val thumbPath: String? = null,
    val contentHash: String? = null,
    val version: Int = 0,
    val deleted: Boolean = false,
)

@kotlinx.serialization.Serializable
@Entity(tableName = "links", primaryKeys = ["pageA", "pageB"])
data class LinkEntity(
    val pageA: String,
    val pageB: String,
    val createdAt: Long,
    val deleted: Boolean = false,
)

@Entity(tableName = "chunks", primaryKeys = ["pageId", "idx"])
data class ChunkEntity(
    val pageId: String,
    /** Band number: covers y from idx*BAND_H to (idx+1)*BAND_H. */
    val idx: Int,
    val yTop: Float,
    val yBottom: Float,
    /** Path relative to the data folder. */
    val filePath: String,
    val hash: String,
    val version: Int,
)

@Dao
interface SignotesDao {
    // folders
    @Query("SELECT * FROM folders WHERE deleted = 0 ORDER BY sortOrder, name")
    fun folders(): Flow<List<FolderEntity>>

    @Upsert
    suspend fun upsertFolder(f: FolderEntity)

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun folder(id: String): FolderEntity?

    @Query("UPDATE notebooks SET folderId = NULL, updatedAt = :now WHERE folderId = :folderId")
    suspend fun clearFolder(folderId: String, now: Long)

    // notebooks
    @Query("SELECT * FROM notebooks WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    fun notebooks(): Flow<List<NotebookEntity>>

    @Query("SELECT * FROM notebooks WHERE id = :id")
    suspend fun notebook(id: String): NotebookEntity?

    @Upsert
    suspend fun upsertNotebook(n: NotebookEntity)

    /** Map position only: does not count as an edit. */
    @Query("UPDATE notebooks SET mapX = :x, mapY = :y WHERE id = :id")
    suspend fun setNotebookPos(id: String, x: Float, y: Float)

    @Query("UPDATE notebooks SET folderId = :folderId, updatedAt = :now WHERE id = :id")
    suspend fun setNotebookFolder(id: String, folderId: String?, now: Long)

    @Query("UPDATE notebooks SET shelved = :shelved, updatedAt = :now WHERE id = :id")
    suspend fun setNotebookShelved(id: String, shelved: Boolean, now: Long)

    // groups
    @Query("SELECT * FROM page_groups WHERE deleted = 0 ORDER BY sortOrder, name")
    fun groups(): Flow<List<GroupEntity>>

    @Upsert
    suspend fun upsertGroup(g: GroupEntity)

    @Query("SELECT * FROM page_groups WHERE id = :id")
    suspend fun group(id: String): GroupEntity?

    @Query("UPDATE pages SET groupId = NULL, updatedAt = :now WHERE groupId = :groupId")
    suspend fun clearGroup(groupId: String, now: Long)

    // pages
    @Query("SELECT * FROM pages WHERE deleted = 0")
    fun pages(): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE id = :id")
    suspend fun page(id: String): PageEntity?

    @Query("SELECT * FROM pages WHERE notebookId = :notebookId AND deleted = 0")
    suspend fun pagesOf(notebookId: String): List<PageEntity>

    @Upsert
    suspend fun upsertPage(p: PageEntity)

    @Query("UPDATE pages SET notebookId = NULL, groupId = NULL, mapX = NULL, mapY = NULL, updatedAt = :now WHERE notebookId = :notebookId")
    suspend fun loosenPagesOf(notebookId: String, now: Long)

    /** Map position only: does not count as an edit. */
    @Query("UPDATE pages SET mapX = :x, mapY = :y WHERE id = :id")
    suspend fun setPagePos(id: String, x: Float, y: Float)

    /** Moving to another notebook drops the group and the old map position. */
    @Query("UPDATE pages SET notebookId = :notebookId, groupId = NULL, folderId = NULL, mapX = NULL, mapY = NULL, updatedAt = :now WHERE id = :id")
    suspend fun setPageNotebook(id: String, notebookId: String?, now: Long)

    @Query("UPDATE pages SET groupId = :groupId, updatedAt = :now WHERE id = :id")
    suspend fun setPageGroup(id: String, groupId: String?, now: Long)

    // links
    @Query("SELECT * FROM links WHERE deleted = 0")
    fun links(): Flow<List<LinkEntity>>

    @Upsert
    suspend fun upsertLink(l: LinkEntity)

    // chunks
    @Query("SELECT * FROM chunks WHERE pageId = :pageId ORDER BY idx")
    suspend fun chunks(pageId: String): List<ChunkEntity>

    @Upsert
    suspend fun upsertChunk(c: ChunkEntity)

    @Query("DELETE FROM chunks WHERE pageId = :pageId AND idx = :idx")
    suspend fun deleteChunk(pageId: String, idx: Int)

    // everything, deleted rows included (sync)
    @Query("SELECT * FROM folders")
    suspend fun allFolders(): List<FolderEntity>

    @Query("SELECT * FROM notebooks")
    suspend fun allNotebooks(): List<NotebookEntity>

    @Query("SELECT * FROM page_groups")
    suspend fun allGroups(): List<GroupEntity>

    @Query("SELECT * FROM pages")
    suspend fun allPages(): List<PageEntity>

    @Query("SELECT * FROM links")
    suspend fun allLinks(): List<LinkEntity>

    @Query("SELECT * FROM chunks")
    suspend fun allChunks(): List<ChunkEntity>
}

@Database(
    entities = [
        FolderEntity::class, NotebookEntity::class, GroupEntity::class,
        PageEntity::class, LinkEntity::class, ChunkEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
@ConstructedBy(SignotesDbConstructor::class)
abstract class SignotesDb : RoomDatabase() {
    abstract fun dao(): SignotesDao
}

/** v1 → v2: notebooks get the shelf flag. */
val MIGRATION_1_2 = androidx.room3.migration.Migration(1, 2) { connection ->
    connection.prepare("ALTER TABLE notebooks ADD COLUMN shelved INTEGER NOT NULL DEFAULT 0").use { it.step() }
}

// Room's compiler generates the actual implementations for each platform.
@Suppress("KotlinNoActualForExpect")
expect object SignotesDbConstructor : RoomDatabaseConstructor<SignotesDb> {
    override fun initialize(): SignotesDb
}
