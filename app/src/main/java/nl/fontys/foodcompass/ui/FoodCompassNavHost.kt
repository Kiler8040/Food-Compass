package nl.fontys.foodcompass.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import android.net.Uri
import kotlinx.coroutines.launch
import nl.fontys.foodcompass.AppContainer
import nl.fontys.foodcompass.FoodCompassApplication
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.repository.StoreState
import nl.fontys.foodcompass.domain.validation.StoreDataValidator
import nl.fontys.foodcompass.ui.calibration.BeaconCheckScreen
import nl.fontys.foodcompass.ui.calibration.BeaconCheckViewModel
import nl.fontys.foodcompass.ui.list.ShoppingListScreen
import nl.fontys.foodcompass.ui.list.ShoppingListViewModel
import nl.fontys.foodcompass.ui.navigation.NavigationScreen
import nl.fontys.foodcompass.ui.navigation.NavigationViewModel
import nl.fontys.foodcompass.ui.recipe.RecipeScreen
import nl.fontys.foodcompass.ui.recipe.RecipeViewModel
import nl.fontys.foodcompass.ui.search.SearchScreen
import nl.fontys.foodcompass.ui.search.SearchViewModel
import nl.fontys.foodcompass.ui.store.StoreMapScreen
import nl.fontys.foodcompass.ui.store.StoreSelectionScreen
import nl.fontys.foodcompass.ui.store.StoreSelectionViewModel
import nl.fontys.foodcompass.data.auth.FirebaseAuthRepository
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.util.Log


//
//  Some of the code (for the beacon connection) was commented out so that API integration
//  to the server can be tested out, for launch to be commented back in
//
object Routes {
    const val LIST = "list"
    const val SEARCH = "search"
    const val MAP = "map"
    const val RECIPE = "recipe"
    const val STORE = "store"
    const val NAVIGATE = "navigate"
    const val BEACONS = "beacons"
}

@Composable
fun appContainer(): AppContainer =
    (LocalContext.current.applicationContext as FoodCompassApplication).container

/*
 * Navigation flow from the design document:
 * Home (list) → recipe (AI extraction) / add products → review list → confirm supermarket →
 * start route → navigate & collect (Picked / Skip) → all items handled → shopping completed.
 */

/** Creates a ViewModel that gets the app's shared objects (no DI framework needed). */
@Composable
inline fun <reified VM : ViewModel> appViewModel(crossinline create: (AppContainer) -> VM): VM {
    val container = appContainer()
    return viewModel(factory = viewModelFactory { initializer { create(container) } })
}

@Composable
fun FoodCompassNavHost(sharedUrl: String? = null, onSharedConsumed: () -> Unit = {}) {
    StoreGate { store ->
        val nav = rememberNavController()
        LaunchedEffect(sharedUrl) {
            if (sharedUrl != null) nav.navigate(Routes.RECIPE) { launchSingleTop = true }
        }
        NavHost(navController = nav, startDestination = Routes.LIST) {
            composable(Routes.LIST) {
                val vm = appViewModel { ShoppingListViewModel(it, store) }
                ShoppingListScreen(
                    viewModel = vm,
                    recipeTab = { onDone ->
                        val recipeVm = appViewModel { RecipeViewModel(it, store) }
                        RecipeScreen(viewModel = recipeVm, onBack = {
                            // After "Add to my list" the screen closes; start empty next time.
                            val added = recipeVm.state.value.addedCount != null
                            if (added) recipeVm.setText("")
                            onDone(added)
                        })
                    },
                    onSearch = { query ->
                        nav.navigate(if (query == null) Routes.SEARCH else "${Routes.SEARCH}?q=${Uri.encode(query)}")
                    },
                    onStartRoute = { if (StoreDataValidator.navigationIssues(store).isEmpty()) nav.navigate(Routes.STORE) },
                    onStoreMap = { nav.navigate(Routes.MAP) },
                    onBeaconCheck = { nav.navigate(Routes.BEACONS) },
                )
            }
            composable(
                "${Routes.SEARCH}?q={q}",
                arguments = listOf(navArgument("q") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                val vm = appViewModel { SearchViewModel(it, store) }
                val initialQuery = entry.arguments?.getString("q")
                LaunchedEffect(initialQuery) { if (initialQuery != null) vm.setQuery(initialQuery) }
                SearchScreen(viewModel = vm, onBack = { nav.popBackStack() })
            }
            composable(Routes.MAP) {
                StoreMapScreen(store = store, onBack = { nav.popBackStack() })
            }
            composable(Routes.RECIPE) {
                val vm = appViewModel { RecipeViewModel(it, store) }
                RecipeScreen(viewModel = vm, onBack = { nav.popBackStack() }, sharedUrl = sharedUrl, onSharedConsumed = onSharedConsumed)
            }
            composable(Routes.STORE) {
                val vm = appViewModel { StoreSelectionViewModel(it, store) }
                StoreSelectionScreen(
                    viewModel = vm,
                    onBack = { nav.popBackStack() },
                    onConfirm = { nav.navigate(Routes.NAVIGATE) { popUpTo(Routes.LIST) } },
                )
            }
            composable(Routes.NAVIGATE) {
                val vm = appViewModel { NavigationViewModel(it, store) }
                NavigationScreen(viewModel = vm, onBack = { nav.popBackStack() })
            }
            composable(Routes.BEACONS) {
                val vm = appViewModel { BeaconCheckViewModel(it, store) }
                BeaconCheckScreen(viewModel = vm, onBack = { nav.popBackStack() })
            }
        }
    }
}

/**
 * Signs in anonymously, then loads the store data once; shows a spinner or an error with retry
 * until it is ready. Without internet the sign-in can fail; the store is then loaded from the
 * copy saved on the phone, so the app keeps working offline.
 */
@Composable
private fun StoreGate(content: @Composable (Store) -> Unit) {
    val container = appContainer()
    val repository = container.storeRepository
    val authRepository = container.firebaseAuthRepository

    val state by repository.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var isAuthenticating by remember { mutableStateOf(true) }

    suspend fun signIn() {
        try {
            val user = authRepository.ensureAuthenticated()
            Log.d("FirebaseAuth", "Authenticated UID: ${user.uid}")
            authRepository.getIdToken()
            Log.d("FirebaseAuth", "ID token obtained")
        } catch (e: Exception) {
            // Not fatal: the store server is then skipped and the saved copy of the store is used.
            Log.e("FirebaseAuth", "Authentication failed", e)
        }
    }

    LaunchedEffect(Unit) {
        signIn()
        isAuthenticating = false
        repository.load()
    }

    when {
        isAuthenticating -> Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(8.dp))
                Text("Signing in...")
            }
        }

        state is StoreState.Ready ->
            content((state as StoreState.Ready).store)

        state is StoreState.Loading -> Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
            }
        }

        state is StoreState.Failed -> Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Could not load the store", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text((state as StoreState.Failed).message, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = {
                    scope.launch {
                        signIn()
                        repository.load(force = true)
                    }
                }) {
                    Text("Try again")
                }
            }
        }
    }
}

