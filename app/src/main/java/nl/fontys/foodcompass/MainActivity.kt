package nl.fontys.foodcompass

import android.os.Bundle
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import nl.fontys.foodcompass.data.source.instagramRecipeUrl
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import nl.fontys.foodcompass.ui.FoodCompassNavHost
import nl.fontys.foodcompass.ui.theme.FoodCompassTheme

class MainActivity : ComponentActivity() {
    private var sharedUrl by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sharedUrl = savedInstanceState?.getString("pending_recipe_url")
        if (savedInstanceState == null) acceptShare(intent)
        enableEdgeToEdge()
        setContent {
            FoodCompassTheme {
                FoodCompassNavHost(sharedUrl = sharedUrl, onSharedConsumed = { sharedUrl = null })
            }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptShare(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pending_recipe_url", sharedUrl)
        super.onSaveInstanceState(outState)
    }

    private fun acceptShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            ?: intent.clipData?.let { if (it.itemCount > 0) it.getItemAt(0).text?.toString() else null }
        val url = text?.let(::instagramRecipeUrl)
        if (url != null) sharedUrl = url
        else Toast.makeText(this, "Share a public Instagram reel or post link.", Toast.LENGTH_LONG).show()
    }
}
