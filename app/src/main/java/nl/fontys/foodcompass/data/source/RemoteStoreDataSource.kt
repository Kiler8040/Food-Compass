package nl.fontys.foodcompass.data.source

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.domain.validation.StoreDataValidator
import java.io.IOException
import javax.net.ssl.HttpsURLConnection
import java.net.URL
import nl.fontys.foodcompass.data.auth.FirebaseAuthRepository
import android.util.Log

/** Downloads the authoritative store; never falls back to the unrelated demo IDs. */
class RemoteStoreDataSource(
    private val storeId: Int,
    private val authRepository: FirebaseAuthRepository,
    private val baseUrl: String = "https://storeserver.taild62fca.ts.net",
) : StoreDataSource {
    override suspend fun loadStore(): Store {
        val token = authRepository.getIdToken()
        return withContext(Dispatchers.IO) {
        val connection = URL("${baseUrl.trimEnd('/')}/api/stores/$storeId/data")
            .openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.setRequestProperty("Accept", "application/json")

            // Attach Firebase authentication token
            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )
            Log.d("RemoteStore",
                "Authorization header added: ${token.isNotBlank()}"
            )
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("Store server returned HTTP $status")
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val store = StoreJson.decodeFromString(RemoteStoreDto.serializer(), body).toDomain()
            require(store.id == storeId) { "Incorrect store returned by server" }
            val issues = StoreDataValidator.validate(store, checkNavigation = false)
            require(issues.isEmpty()) { issues.joinToString("\n") }
            store
        } finally {
            connection.disconnect()
        }
    }
}}
