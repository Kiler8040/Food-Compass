package nl.fontys.foodcompass.data.source

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import nl.fontys.foodcompass.data.auth.FirebaseAuthRepository
import android.util.Log

@Serializable
data class RecipeRequest(
    @SerialName("store_id") val storeId: Int,
    val recipe: String,
    @SerialName("input_type") val inputType: String,
    @SerialName("response_version") val responseVersion: Int,
)

@Serializable
data class AiProduct(
    @SerialName("product_id") val productId: Int,
    val name: String,
    @SerialName("store_id") val storeId: Int,
    @SerialName("pickup_point_id") val pickupPointId: Int? = null,
    val quantity: String? = null,
    val unit: String? = null,
    val similarity: Double? = null,
)

@Serializable
data class AiIngredient(
    val ingredient: String,
    val quantity: String? = null,
    val unit: String? = null,
    val product: AiProduct? = null,
    val candidates: List<AiProduct> = emptyList(),
)

class AiApiClient(
    private val authRepository: FirebaseAuthRepository,
    private val baseUrl: String = "https://storeserver.taild62fca.ts.net:8443",
) {
    suspend fun processRecipe(recipe: String, storeId: Int): List<AiIngredient> {
        val instagram = instagramRecipeUrl(recipe)
        val input = instagram ?: recipe.trim()
        val token = authRepository.getIdToken()
        return withContext(Dispatchers.IO)
        {
            val connection = URL("${baseUrl.trimEnd('/')}/process-recipe")
                .openConnection() as HttpsURLConnection
            try {
                connection.requestMethod = "POST"
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15000
                connection.readTimeout = 120000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Authorization", "Bearer $token")
                Log.d(
                    "AiApiClient",
                    "Authorization header added: ${token.isNotBlank()}"
                )
                val body = StoreJson.encodeToString(RecipeRequest.serializer(), RecipeRequest(storeId, input, if (instagram == null) "text" else "instagram", 2))
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                if (status !in 200..299) throw IOException("AI server returned HTTP $status")
                val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                StoreJson.decodeFromString(ListSerializer(AiIngredient.serializer()), response)
            } finally {
                connection.disconnect()
            }
        }
    }
}
