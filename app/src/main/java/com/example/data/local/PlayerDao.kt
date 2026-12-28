package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PlayerDao {
    // --- Playlists ---
    @Query("SELECT * FROM playlists ORDER BY updatedAt DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY sortOrder ASC, addedAt ASC")
    fun observePlaylistItems(playlistId: String): Flow<List<PlaylistItemEntity>>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY sortOrder ASC, addedAt ASC")
    suspend fun getPlaylistItems(playlistId: String): List<PlaylistItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET name = :name, updatedAt = :updatedAt WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: String, name: String, updatedAt: Long)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistItems(items: List<PlaylistItemEntity>)

    @Query("DELETE FROM playlist_items WHERE rowId = :rowId")
    suspend fun deletePlaylistItem(rowId: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId")
    suspend fun clearPlaylistItems(playlistId: String)

    @Transaction
    suspend fun replacePlaylistItems(playlistId: String, items: List<PlaylistItemEntity>) {
        clearPlaylistItems(playlistId)
        insertPlaylistItems(items)
    }

    // --- Bookmarks ---
    @Query("SELECT * FROM media_bookmarks WHERE mediaId = :mediaId ORDER BY positionMs ASC")
    fun observeBookmarksForMedia(mediaId: String): Flow<List<MediaBookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: MediaBookmarkEntity): Long

    @Query("UPDATE media_bookmarks SET label = :label WHERE id = :bookmarkId")
    suspend fun renameBookmark(bookmarkId: Long, label: String)

    @Query("DELETE FROM media_bookmarks WHERE id = :bookmarkId")
    suspend fun deleteBookmark(bookmarkId: Long)

    // --- Playback History & Recently Played ---
    @Query("SELECT * FROM playback_history ORDER BY lastPlayedAt DESC LIMIT :limit")
    fun observeHistory(limit: Int = 100): Flow<List<PlaybackHistoryEntity>>

    @Query("SELECT * FROM playback_history WHERE mediaId = :mediaId LIMIT 1")
    suspend fun getHistoryEntry(mediaId: String): PlaybackHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistory(entry: PlaybackHistoryEntity)

    @Query("DELETE FROM playback_history WHERE mediaId = :mediaId")
    suspend fun deleteHistoryEntry(mediaId: String)

    @Query("DELETE FROM playback_history")
    suspend fun clearHistory()

    // --- Favorites ---
    @Query("SELECT * FROM favorite_tracks ORDER BY addedAt DESC")
    fun observeFavorites(): Flow<List<FavoriteTrackEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_tracks WHERE mediaId = :mediaId)")
    fun observeIsFavorite(mediaId: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFavorite(item: FavoriteTrackEntity)

    @Query("DELETE FROM favorite_tracks WHERE mediaId = :mediaId")
    suspend fun removeFavorite(mediaId: String)

    // --- Saved Queue ---
    @Query("SELECT * FROM saved_queue_items ORDER BY sortOrder ASC")
    fun observeSavedQueue(): Flow<List<SavedQueueItemEntity>>

    @Query("SELECT * FROM saved_queue_items ORDER BY sortOrder ASC")
    suspend fun getSavedQueue(): List<SavedQueueItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQueueItems(items: List<SavedQueueItemEntity>)

    @Query("DELETE FROM saved_queue_items")
    suspend fun clearSavedQueue()

    @Transaction
    suspend fun replaceSavedQueue(items: List<SavedQueueItemEntity>) {
        clearSavedQueue()
        insertQueueItems(items)
    }

    // --- Custom 10-band EQ Presets ---
    @Query("SELECT * FROM eq_custom_presets ORDER BY createdAt DESC")
    fun observeCustomEqPresets(): Flow<List<EqCustomPresetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCustomEqPreset(preset: EqCustomPresetEntity)

    @Query("UPDATE eq_custom_presets SET name = :name WHERE id = :id")
    suspend fun renameCustomEqPreset(id: String, name: String)

    @Query("DELETE FROM eq_custom_presets WHERE id = :id")
    suspend fun deleteCustomEqPreset(id: String)
}
