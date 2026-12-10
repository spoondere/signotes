package app.signotes.sync

import app.signotes.platform.Platform
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The signed-in Microsoft account. The refresh token stays in the app's private storage. */
@Serializable
data class SyncAccount(val refreshToken: String, val name: String = "", val email: String = "")

/** A file or folder in /Signotes as last seen in OneDrive. */
@Serializable
data class RemoteItem(val name: String, val parent: String? = null, val folder: Boolean = false, val tag: String? = null)

/** A file as it was when both sides last agreed: its content hash here and its version tag in OneDrive. */
@Serializable
data class Synced(val hash: String, val tag: String)

@Serializable
data class SyncState(
    val rootId: String? = null,
    /** True when this account's OneDrive can't list changes in one folder (work or school accounts). */
    val wholeDrive: Boolean = false,
    val deltaLink: String? = null,
    val items: MutableMap<String, RemoteItem> = HashMap(),
    val synced: MutableMap<String, Synced> = HashMap(),
    val lastSync: Long = 0,
)

/**
 * Sync's own files: the account in <data>/sync (one per device, shared by every constellation), and
 * one constellation's sync state in [stateDir] (Main's is <data>/sync, where it has always been).
 */
class SyncStore(private val stateDir: String = Platform.dataDir() + "/sync") {
    private val dir = Platform.dataDir() + "/sync"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var cachedAccount: SyncAccount? = null
    private var accountLoaded = false

    fun account(): SyncAccount? {
        if (!accountLoaded) {
            cachedAccount = Platform.readBytes("$dir/account.json")?.let {
                try { json.decodeFromString(SyncAccount.serializer(), it.decodeToString()) } catch (_: Exception) { null }
            }
            accountLoaded = true
        }
        return cachedAccount
    }

    fun saveAccount(a: SyncAccount) {
        Platform.makeDirs(dir)
        Platform.writeBytesAtomic("$dir/account.json", json.encodeToString(SyncAccount.serializer(), a).encodeToByteArray())
        cachedAccount = a
        accountLoaded = true
    }

    fun loadState(): SyncState = Platform.readBytes("$stateDir/state.json")?.let {
        try { json.decodeFromString(SyncState.serializer(), it.decodeToString()) } catch (_: Exception) { null }
    } ?: SyncState()

    fun saveState(s: SyncState) {
        Platform.makeDirs(stateDir)
        Platform.writeBytesAtomic("$stateDir/state.json", json.encodeToString(SyncState.serializer(), s).encodeToByteArray())
    }

    /** Forgets this constellation's sync state only (the account stays). */
    fun clearState() = Platform.deleteFile("$stateDir/state.json")

    /** Signing out forgets the account and what was synced; notes on this device stay. */
    fun clear() {
        Platform.deleteFile("$dir/account.json")
        Platform.deleteFile("$stateDir/state.json")
        cachedAccount = null
        accountLoaded = true
    }
}
