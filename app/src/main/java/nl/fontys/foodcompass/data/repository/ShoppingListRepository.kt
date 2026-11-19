package nl.fontys.foodcompass.data.repository

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import nl.fontys.foodcompass.data.model.ShoppingItem
import nl.fontys.foodcompass.data.source.StoreJson

/**
 * The customer's shopping list, kept on the phone only (no account, no personal data leaves the
 * device – see "Data privacy concerns" in the risk assessment). Survives app restarts so the list
 * can be prepared at home before going to the store.
 */
class ShoppingListRepository(
    context: Context,
    storageName: String = "shopping_list",
) {
    private val prefs = context.getSharedPreferences(storageName, Context.MODE_PRIVATE)
    private val _items = MutableStateFlow(read())
    val items: StateFlow<List<ShoppingItem>> = _items.asStateFlow()

    fun add(
        productId: Int,
        quantity: Int = 1,
        note: String? = null,
        recipeAmounts: List<String> = emptyList(),
    ) = mutate { list ->
        val existing = list.firstOrNull { it.productId == productId }
        if (existing == null) {
            list + ShoppingItem(productId, quantity, note, recipeAmounts)
        } else {
            list.map {
                if (it.productId == productId) {
                    it.copy(
                        quantity = it.quantity + quantity,
                        note = mergeNotes(it.note, note),
                        recipeAmounts = it.recipeAmounts + recipeAmounts,
                    )
                } else it
            }
        }
    }

    fun setQuantity(productId: Int, quantity: Int) = mutate { list ->
        if (quantity <= 0) list.filterNot { it.productId == productId }
        else list.map { if (it.productId == productId) it.copy(quantity = quantity) else it }
    }

    fun remove(productId: Int) = mutate { list -> list.filterNot { it.productId == productId } }

    /** Replace a product by an alternative (e.g. a discounted near-expiry product), keeping quantity. */
    fun replace(oldProductId: Int, newProductId: Int) = mutate { list ->
        val old = list.firstOrNull { it.productId == oldProductId } ?: return@mutate list
        val withoutOld = list.filterNot { it.productId == oldProductId }
        if (withoutOld.any { it.productId == newProductId }) withoutOld
        else withoutOld + old.copy(productId = newProductId)
    }

    fun clear() = mutate { emptyList() }

    private fun mutate(block: (List<ShoppingItem>) -> List<ShoppingItem>) {
        _items.update(block)
        write(_items.value)
    }

    private fun read(): List<ShoppingItem> = runCatching {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        StoreJson.decodeFromString(ListSerializer(StoredItem.serializer()), raw)
            .map { ShoppingItem(it.productId, it.quantity, it.note, it.recipeAmounts) }
    }.getOrDefault(emptyList())

    private fun write(items: List<ShoppingItem>) {
        val raw = StoreJson.encodeToString(
            ListSerializer(StoredItem.serializer()),
            items.map { StoredItem(it.productId, it.quantity, it.note, it.recipeAmounts) },
        )
        prefs.edit().putString(KEY, raw).apply()
    }

    private fun mergeNotes(a: String?, b: String?): String? = when {
        a.isNullOrBlank() -> b
        b.isNullOrBlank() || a.contains(b) -> a
        else -> "$a · $b"
    }

    @Serializable
    private data class StoredItem(
        val productId: Int,
        val quantity: Int,
        val note: String? = null,
        val recipeAmounts: List<String> = emptyList(),
    )

    private companion object {
        const val KEY = "items_v1"
    }
}
