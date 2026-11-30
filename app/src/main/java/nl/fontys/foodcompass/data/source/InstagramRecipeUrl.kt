package nl.fontys.foodcompass.data.source

import java.net.URI

/** Extract a public Instagram post/reel URL from pasted or shared text. */
fun instagramRecipeUrl(text: String): String? {
    val pattern = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
    for (match in pattern.findAll(text)) {
        val uri = runCatching { URI(match.value.trimEnd('.', ',', ')', ']', '"', '\'')) }.getOrNull() ?: continue
        if (uri.host?.lowercase() !in setOf("instagram.com", "www.instagram.com")) continue
        if (uri.userInfo != null || uri.port != -1) continue
        val parts = (uri.path ?: "").trim('/').split('/')
        if (parts.size == 2 && parts[0] in setOf("p", "reel", "tv") &&
            parts[1].matches(Regex("[A-Za-z0-9_-]+"))) {
            return "https://www.instagram.com/${parts[0]}/${parts[1]}/"
        }
    }
    return null
}
