package nl.fontys.foodcompass.data.source

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.fontys.foodcompass.data.auth.FirebaseAuthRepository
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.domain.validation.StoreDataValidator
import java.io.File
import java.io.IOException
import java.net.URL
import java.text.DateFormat
import java.util.Date
import javax.net.ssl.HttpsURLConnection

/**
 * Downloads the authoritative store; never falls back to the unrelated demo IDs.
 *
 * Order: live server → the last good server response saved on this phone. The app holds no store
 * data of its own; the saved copy uses the same server ids, so the shopping list and the routes stay
 * valid offline.
 */
class RemoteStoreDataSource(
    private val storeId: Int,
    private val authRepository: FirebaseAuthRepository,
    private val offlineCopy: OfflineStoreCopy? = null,
    private val baseUrl: String = SERVER_BASE_URL,
) : StoreDataSource {
    override suspend fun loadStore(): Store = loadStoreWithSource().store

    override suspend fun loadStoreWithSource(): StoreLoad {
        val serverError = try {
            val body = download()
            val store = parseServerStore(body, storeId)
            offlineCopy?.save(body)
            return StoreLoad(store)
        } catch (e: Exception) {
            Log.w(TAG, "Store server not reachable, trying the saved copy", e)
            e
        }
        val copy = offlineCopy ?: throw serverError
        copy.loadSaved()?.let { (body, savedAt) ->
            runCatching { parseServerStore(body, storeId) }
                .onFailure { Log.w(TAG, "Saved copy is not usable", it) }
                .getOrNull()
                ?.let { store ->
                    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(savedAt))
                    return StoreLoad(store, "Offline – saved copy from $date")
                }
        }
        throw IOException(
            "The store server cannot be reached and there is no saved copy of the store. " +
                "Check the internet connection and try again.",
            serverError,
        )
    }

    /** One retry with a fresh token when the server rejects the current one (HTTP 401). */
    private suspend fun download(): String = try {
        download(authRepository.getIdToken())
    } catch (e: TokenRejected) {
        download(authRepository.getIdToken(forceRefresh = true))
    }

    private suspend fun download(token: String): String {
        return withContext(Dispatchers.IO) {
            // Whole store in one response: layout, products, stock with expiry dates and discounts
            val connection = URL("${baseUrl.trimEnd('/')}/api/stores/$storeId/data-v2")
                .openConnection() as HttpsURLConnection
            try {
                connection.requestMethod = "GET"
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.setRequestProperty("Accept", "application/json")
                // Attach Firebase authentication token
                connection.setRequestProperty("Authorization", "Bearer $token")
                Log.d(TAG, "Authorization header added: ${token.isNotBlank()}")
                val status = connection.responseCode
                if (status == 401) throw TokenRejected()
                if (status !in 200..299) throw IOException("Store server returned HTTP $status")
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
    }

    private class TokenRejected : IOException("Store server rejected the sign-in token (HTTP 401)")

    private companion object {
        const val TAG = "RemoteStore"
    }
}

/** The team's AppServer: the only public entry point for the store data and the AI recipe service. */
const val SERVER_BASE_URL = "https://appserver.taild62fca.ts.net"

/** Parses and checks one server response (live, saved or built-in) for [storeId]. */
fun parseServerStore(body: String, storeId: Int): Store {
    val store = StoreJson.decodeFromString(RemoteStoreDto.serializer(), body).toDomain()
    require(store.id == storeId) { "Incorrect store returned by server" }
    val issues = StoreDataValidator.validate(store, checkNavigation = false)
    require(issues.isEmpty()) { issues.joinToString("\n") }
    return store
}

/** The last good server response on this phone. */
class OfflineStoreCopy(context: Context, storeId: Int) {
    private val file = File(context.filesDir, "store_server_$storeId.json")

    suspend fun save(body: String) = withContext(Dispatchers.IO) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(body, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }.onFailure { Log.w("OfflineStoreCopy", "Could not save the store copy", it) }
        Unit
    }

    /** Saved text and the time it was saved, or null when nothing was saved yet. */
    suspend fun loadSaved(): Pair<String, Long>? = withContext(Dispatchers.IO) {
        if (!file.isFile) null else runCatching { file.readText(Charsets.UTF_8) to file.lastModified() }.getOrNull()
    }
}
