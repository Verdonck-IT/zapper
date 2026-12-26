package be.verdonckit.zapper.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** Eén titel van één provider. `key` = "<providerId>:<itemId>". */
@Entity(tableName = "items", primaryKeys = ["key"], indices = [Index("providerId"), Index("dedupKey")])
data class ItemEntity(
    val key: String,
    val providerId: String,
    val itemId: String,
    val kind: String,
    val title: String,
    val description: String?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val logoUrl: String?,
    val playableId: String?,
    val year: Int?,
    /** Genormaliseerde titel(+jaar) om dezelfde reeks over providers heen samen te nemen. */
    val dedupKey: String,
    /** Positie in de lijst van de provider; sorteren hierop mengt providers vanzelf. */
    val rank: Int,
    val syncedAt: Long,
)

@Entity(tableName = "item_categories", primaryKeys = ["itemKey", "category"], indices = [Index("category")])
data class ItemCategoryEntity(
    val itemKey: String,
    val category: String,
    /** Positie binnen deze categorie bij de zender. Rijen sorteren hierop: positie 0 van elke zender eerst. */
    val position: Int,
)

@Entity(tableName = "progress", primaryKeys = ["playableKey"])
data class ProgressEntity(
    /** "<providerId>:<playableId>" */
    val playableKey: String,
    val providerId: String,
    val playableId: String,
    val itemKey: String?,
    val title: String,
    val imageUrl: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
)

/**
 * Eén item uit de eigen "Verder kijken"-lijst van een platform ([be.verdonckit.zapper.api.StreamingProvider.continueWatching]).
 * Wordt per provider volledig vervangen bij elke verversing.
 */
@Entity(tableName = "remote_continue", primaryKeys = ["playableKey"], indices = [Index("providerId"), Index("itemKey")])
data class RemoteContinueEntity(
    /** "<providerId>:<playableId>" */
    val playableKey: String,
    val providerId: String,
    val playableId: String,
    val itemKey: String?,
    val itemTitle: String,
    val episodeTitle: String,
    val imageUrl: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    /** 0 = nog niet begonnen (volgende aflevering die het platform voorstelt). */
    val positionMs: Long,
    val durationMs: Long,
    /** Volgorde van het platform. */
    val sortOrder: Int,
    val fetchedAt: Long,
)

/**
 * "Mijn lijst" van een platform. Bevat genoeg om de titel te tonen en te openen, ook als die
 * (nog) niet in de catalogus-index zit. Per provider vervangen bij elke verversing.
 */
@Entity(tableName = "my_list", primaryKeys = ["key"], indices = [Index("providerId")])
data class MyListEntity(
    /** Zelfde sleutel als [ItemEntity.key]: "<providerId>:<itemId>". */
    val key: String,
    val providerId: String,
    val itemId: String,
    val kind: String,
    val title: String,
    val description: String?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val logoUrl: String?,
    val playableId: String?,
    val sortOrder: Int,
    val addedAt: Long,
) {
    fun toItem(): ItemEntity = ItemEntity(
        key = key, providerId = providerId, itemId = itemId, kind = kind, title = title, description = description,
        posterUrl = posterUrl, backdropUrl = backdropUrl, logoUrl = logoUrl, playableId = playableId, year = null,
        dedupKey = "mylist|$key", rank = sortOrder, syncedAt = addedAt,
    )
}

/**
 * Eén live bekeken uitzending (zie [LiveHistory]), met wat er daarna on demand klaarstaat. Enkel op dit toestel.
 * Telt pas mee vanaf [LiveHistory.MIN_WATCH_MS].
 */
@Entity(tableName = "live_watch", primaryKeys = ["id"], indices = [Index("updatedAt"), Index("itemKey")])
data class LiveWatchEntity(
    val id: String,
    /** [ItemEntity.key] van de zender. */
    val channelKey: String,
    val channelTitle: String,
    val providerId: String,
    val title: String,
    val episodeTitle: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val imageUrl: String?,
    val platformItemId: String?,
    val watchedMs: Long = 0,
    val updatedAt: Long = 0,
    /** Tot het einde gekeken: stel de volgende aflevering voor, anders dezelfde. */
    val finished: Boolean = false,
    /** Uit "Verder kijken" gehaald; telt nog wel mee voor de voorstellen. */
    val dismissed: Boolean = false,
    /** Programma in de catalogus, als het gekoppeld kon worden. */
    val itemKey: String? = null,
    /** [LiveHistory.FOLLOW_EPISODE], FOLLOW_PROGRAM of FOLLOW_NONE; null = nog niet gezocht. */
    val followState: String? = null,
    val followPlayableId: String? = null,
    val followTitle: String? = null,
    val followSeason: Int? = null,
    val followEpisode: Int? = null,
    val followImageUrl: String? = null,
    val followCheckedAt: Long = 0,
)

/** Stand van een titel in "Mijn lijst" (zie [MyListStatus]). Enkel op dit toestel. */
@Entity(tableName = "list_status", primaryKeys = ["key"])
data class ListStatusEntity(
    /** [MyListEntity.key] */
    val key: String,
    /** Sinds wanneer Zapper de titel in de lijst ziet; 0 = stond er al bij de eerste keer. */
    val firstSeenAt: Long,
    /** Wanneer de recentste aflevering online kwam; null = onbekend. */
    val newestEpisodeAt: Long? = null,
    val lastEpisodeId: String? = null,
    /** Alles bekeken en nog niets nieuws. */
    val finished: Boolean = false,
    val checkedAt: Long = 0,
)

/** Laatste keer dat een programma in primetime op tv was, volgens de tv-gids. */
@Entity(tableName = "aired", primaryKeys = ["itemKey"])
data class AiredEntity(val itemKey: String, val at: Long)

data class WatchedItem(val itemKey: String, val updatedAt: Long)

data class KeyTitle(val key: String, val title: String)

@Dao
interface CatalogDao {

    /**
     * Eén rij op het startscherm. Sorteert op de positie binnen de categorie, zodat zenders
     * om beurten verschijnen. Bij dezelfde titel op meerdere zenders kiest SQLite de rij met
     * de laagste score (MIN met bare columns); een versie zonder beeld krijgt een strafpunt.
     */
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT items.*, MIN(ic.position + CASE WHEN items.backdropUrl IS NULL AND items.posterUrl IS NULL THEN 1000000 ELSE 0 END) AS score
        FROM items
        JOIN item_categories AS ic ON ic.itemKey = items.key
        WHERE ic.category = :category
        GROUP BY items.dedupKey
        ORDER BY score, items.title
        LIMIT :limit
        """,
    )
    fun rowFor(category: String, limit: Int = 40): Flow<List<ItemEntity>>

    @Query("SELECT DISTINCT category FROM item_categories")
    fun categoriesWithContent(): Flow<List<String>>

    @Query("SELECT * FROM items WHERE key = :key")
    suspend fun item(key: String): ItemEntity?

    /** Om programma's terug te vinden op titel (bv. "Kijk verder"-kaarten zonder programma-id). */
    @Query("SELECT key, title FROM items WHERE providerId = :providerId")
    suspend fun titlesFor(providerId: String): List<KeyTitle>

    @Query("SELECT * FROM items WHERE dedupKey = :dedupKey ORDER BY providerId")
    suspend fun sameTitle(dedupKey: String): List<ItemEntity>

    @Query("SELECT * FROM items WHERE title LIKE '%' || :q || '%' GROUP BY dedupKey ORDER BY rank LIMIT 60")
    fun search(q: String): Flow<List<ItemEntity>>

    /** Alles voor het zoekscherm; ontdubbelen en filteren gebeurt in het geheugen (enkele duizenden rijen). */
    @Query("SELECT * FROM items ORDER BY title")
    fun allItems(): Flow<List<ItemEntity>>

    /** Live-zenders in de volgorde van de providers. */
    @Query("SELECT * FROM items WHERE kind = 'LIVE' ORDER BY providerId, rank")
    fun liveChannels(): Flow<List<ItemEntity>>

    @Query("SELECT * FROM item_categories")
    fun allItemCategories(): Flow<List<ItemCategoryEntity>>

    @Query("SELECT category FROM item_categories WHERE itemKey = :itemKey")
    suspend fun categoriesOf(itemKey: String): List<String>

    @Query("SELECT COUNT(*) FROM items")
    suspend fun count(): Int

    @Query("DELETE FROM items WHERE providerId = :providerId")
    suspend fun deleteItems(providerId: String)

    @Query("DELETE FROM item_categories WHERE itemKey LIKE :providerId || ':%'")
    suspend fun deleteCategories(providerId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<ItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(categories: List<ItemCategoryEntity>)

    /** Atomisch vervangen: de UI ziet nooit een halve catalogus. */
    @Transaction
    suspend fun replaceProvider(providerId: String, items: List<ItemEntity>, categories: List<ItemCategoryEntity>) {
        deleteCategories(providerId)
        deleteItems(providerId)
        insertItems(items)
        insertCategories(categories)
    }

    // ---- voortgang ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveProgress(progress: ProgressEntity)

    @Query("SELECT * FROM progress WHERE playableKey = :playableKey")
    suspend fun progress(playableKey: String): ProgressEntity?

    @Query("SELECT * FROM progress WHERE providerId = :providerId AND playableId IN (:playableIds)")
    suspend fun progressFor(providerId: String, playableIds: List<String>): List<ProgressEntity>

    @Query("SELECT * FROM progress WHERE itemKey = :itemKey")
    suspend fun progressForItem(itemKey: String): List<ProgressEntity>

    @Query("SELECT * FROM progress WHERE updatedAt > :since ORDER BY updatedAt DESC")
    fun recentProgress(since: Long): Flow<List<ProgressEntity>>

    @Query(
        """
        SELECT * FROM progress
        WHERE positionMs > 60000 AND (durationMs = 0 OR positionMs < durationMs * 0.92)
        ORDER BY updatedAt DESC LIMIT 20
        """,
    )
    fun continueWatching(): Flow<List<ProgressEntity>>

    /** Alle programma's die je hier keek, met het laatste moment: basis voor de voorstellen. */
    @Query("SELECT itemKey, MAX(updatedAt) AS updatedAt FROM progress WHERE itemKey IS NOT NULL AND positionMs > 60000 GROUP BY itemKey ORDER BY updatedAt DESC LIMIT 200")
    fun watchedItems(): Flow<List<WatchedItem>>

    @Query("DELETE FROM progress")
    suspend fun clearProgress()

    // ---- live bekeken ----

    @Query("SELECT * FROM live_watch WHERE id = :id")
    suspend fun liveWatch(id: String): LiveWatchEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveLiveWatch(entry: LiveWatchEntity)

    /** Enkel de follow-up wegschrijven: intussen kan er verder gekeken zijn. */
    @Transaction
    suspend fun updateFollowUp(id: String, r: LiveWatchEntity) {
        val current = liveWatch(id) ?: return
        saveLiveWatch(
            current.copy(
                itemKey = r.itemKey, followState = r.followState, followPlayableId = r.followPlayableId, followTitle = r.followTitle,
                followSeason = r.followSeason, followEpisode = r.followEpisode, followImageUrl = r.followImageUrl,
                followCheckedAt = if (current.finished == r.finished) r.followCheckedAt else 0,
            ),
        )
    }

    @Query("SELECT * FROM live_watch WHERE watchedMs >= :minMs ORDER BY updatedAt DESC LIMIT 200")
    fun liveWatches(minMs: Long): Flow<List<LiveWatchEntity>>

    @Query("SELECT * FROM live_watch WHERE watchedMs >= :minMs AND updatedAt > :since AND dismissed = 0 ORDER BY updatedAt DESC LIMIT 40")
    suspend fun liveWatchesSince(minMs: Long, since: Long): List<LiveWatchEntity>

    /** De aflevering die na live kijken klaarstaat voor dit programma. */
    @Query("SELECT followPlayableId FROM live_watch WHERE itemKey = :itemKey AND followPlayableId IS NOT NULL ORDER BY updatedAt DESC LIMIT 1")
    suspend fun liveFollowUp(itemKey: String): String?

    @Query("UPDATE live_watch SET dismissed = 1 WHERE itemKey = (SELECT itemKey FROM live_watch WHERE id = :id) OR id = :id")
    suspend fun dismissLiveWatch(id: String)

    @Query("DELETE FROM live_watch WHERE (watchedMs < :minMs AND updatedAt < :shortBefore) OR updatedAt < :allBefore")
    suspend fun pruneLiveWatches(minMs: Long, shortBefore: Long, allBefore: Long)

    @Query("DELETE FROM live_watch")
    suspend fun clearLiveWatches()

    // ---- Mijn lijst ----

    @Query("SELECT * FROM my_list ORDER BY addedAt DESC, sortOrder")
    fun myList(): Flow<List<MyListEntity>>

    @Query("SELECT * FROM my_list WHERE key = :key")
    suspend fun myListEntry(key: String): MyListEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM my_list WHERE key = :key)")
    fun isInMyList(key: String): Flow<Boolean>

    @Query("SELECT * FROM list_status")
    fun listStatus(): Flow<List<ListStatusEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveListStatus(rows: List<ListStatusEntity>)

    @Query("DELETE FROM list_status WHERE key NOT IN (SELECT key FROM my_list)")
    suspend fun pruneListStatus()

    /** Alles opnieuw laten nakijken (na het wissen van de kijkgeschiedenis). */
    @Query("UPDATE list_status SET checkedAt = 0")
    suspend fun recheckListStatus()

    @Query("SELECT * FROM aired WHERE at > :since")
    fun airedSince(since: Long): Flow<List<AiredEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveAired(rows: List<AiredEntity>)

    @Query("DELETE FROM aired WHERE at < :before")
    suspend fun pruneAired(before: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMyList(entries: List<MyListEntity>)

    @Query("DELETE FROM my_list WHERE key = :key")
    suspend fun deleteMyList(key: String)

    @Query("DELETE FROM my_list WHERE providerId = :providerId")
    suspend fun deleteMyListFor(providerId: String)

    @Transaction
    suspend fun replaceMyList(providerId: String, entries: List<MyListEntity>) {
        deleteMyListFor(providerId)
        insertMyList(entries)
    }

    // ---- "verder kijken" van de platformen ----

    @Query("SELECT * FROM remote_continue ORDER BY sortOrder")
    fun remoteContinue(): Flow<List<RemoteContinueEntity>>

    @Query("SELECT * FROM remote_continue WHERE itemKey = :itemKey ORDER BY sortOrder")
    suspend fun remoteContinueForItem(itemKey: String): List<RemoteContinueEntity>

    @Query("SELECT * FROM remote_continue WHERE playableKey = :playableKey")
    suspend fun remoteContinueEntry(playableKey: String): RemoteContinueEntity?

    @Query("DELETE FROM remote_continue WHERE playableKey = :playableKey")
    suspend fun deleteRemoteContinueEntry(playableKey: String)

    @Query("DELETE FROM progress WHERE playableKey = :playableKey")
    suspend fun deleteProgress(playableKey: String)

    @Query("DELETE FROM remote_continue WHERE providerId = :providerId")
    suspend fun deleteRemoteContinue(providerId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRemoteContinue(entries: List<RemoteContinueEntity>)

    @Transaction
    suspend fun replaceRemoteContinue(providerId: String, entries: List<RemoteContinueEntity>) {
        deleteRemoteContinue(providerId)
        insertRemoteContinue(entries)
    }
}

@Database(
    entities = [ItemEntity::class, ItemCategoryEntity::class, ProgressEntity::class, RemoteContinueEntity::class, MyListEntity::class, LiveWatchEntity::class,
        ListStatusEntity::class, AiredEntity::class],
    version = 6,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6)],
)
abstract class ZapperDatabase : RoomDatabase() {
    abstract fun catalog(): CatalogDao

    companion object {
        fun create(context: Context) =
            Room.databaseBuilder(context, ZapperDatabase::class.java, "zapper.db")
                // Index is volledig opnieuw op te bouwen; enkel voortgang gaat verloren bij schemawijziging.
                .fallbackToDestructiveMigration()
                .build()
    }
}
