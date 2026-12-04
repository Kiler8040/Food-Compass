package nl.fontys.foodcompass.data.auth

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.tasks.await

class FirebaseAuthRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    suspend fun ensureAuthenticated(): FirebaseUser {
        // Reuse the existing user if one is already signed in.
        auth.currentUser?.let { return it }

        // Otherwise, create an anonymous user.
        return auth.signInAnonymously().await().user
            ?: throw IllegalStateException("Anonymous sign-in failed")
    }

    /** [forceRefresh] = true after the server rejected the token (HTTP 401). */
    suspend fun getIdToken(forceRefresh: Boolean = false): String {
        val user = ensureAuthenticated()

        return user.getIdToken(forceRefresh).await().token
            ?: throw IllegalStateException("Could not obtain Firebase ID token")
    }
}