package com.hdrdualcontroller.app.ui.main

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.psn.PsnHistory
import com.hdrdualcontroller.app.psn.HistoryHttpException
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.tvActivate
import com.hdrdualcontroller.app.ui.rememberTelevision
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import com.hdrdualcontroller.app.psn.PsnAccountStore
import org.json.JSONArray
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal class GameRoute(val id: String, val name: String, val local: Boolean, val ps5: Boolean, val connect: () -> Unit)

private fun <T> getUrl(url: URL, token: String?, read: (java.io.InputStream) -> T): T {
    val conn = url.openConnection() as HttpsURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 5000
        conn.readTimeout = 6000
        if (token != null) conn.setRequestProperty("Authorization", "Bearer " + token)
        if (conn.responseCode != 200) throw HistoryHttpException(conn.responseCode)
        return conn.inputStream.use(read)
    } finally { conn.disconnect() }
}

private fun fetchRecent(context: Context): List<RecentGame> {
    val json = PsnHistory.fetchTitlesJson(context)
    val rows = json.optJSONArray("titles") ?: json.optJSONArray("games")
        ?: throw org.json.JSONException("PSN history response had no titles")
    return (0 until rows.length()).mapNotNull { i ->
        val row = rows.optJSONObject(i) ?: return@mapNotNull null
        val platform = row.optString("category") + row.optString("platform") + row.optString("titleId")
        val name = row.optString("name").ifBlank { row.optString("titleName") }.ifBlank { row.optString("localizedName") }.trim()
        if (name.isBlank()) null else RecentGame(name,
            row.optString("imageUrl").ifBlank { row.optString("titleImageUrl") }.ifBlank { row.optString("localizedImageUrl") },
            platform.contains("PS5", true) || platform.contains("PPSA"), row.optString("lastPlayedDateTime"), row.optString("titleId"))
    }.sortedByDescending { it.date }.distinctBy { it.key }.take(12)
}

// Store only non-secret game metadata, never PSN tokens or console addresses.
// Account history is keyed by the active PSN identity; local observations have a separate device cache.
internal data class HistoryResult(val games: List<RecentGame>, val message: String? = null)

private fun decodeHistory(raw: String?): List<RecentGame> = runCatching {
    val rows = JSONArray(raw ?: "[]")
    (0 until minOf(rows.length(), 12)).mapNotNull { i ->
        val row = rows.optJSONObject(i) ?: return@mapNotNull null
        RecentGame(row.optString("name"), row.optString("image"), row.optBoolean("ps5"),
            row.optString("date"), row.optString("titleId"), row.optBoolean("local"),
            row.optString("console"))
            .takeIf { it.name.isNotBlank() }
    }
}.getOrDefault(emptyList())

private fun encodeHistory(games: List<RecentGame>): String = JSONArray().apply {
    games.forEach { game ->
        put(JSONObject().put("name", game.name).put("image", game.image).put("ps5", game.ps5)
            .put("date", game.date).put("titleId", game.titleId).put("local", game.locallyDetected)
            .put("console", game.lastConsole))
    }
}.toString()

private fun accountCacheKey(accountId: String): String =
    MessageDigest.getInstance("SHA-256").digest(accountId.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }

internal fun cachedRecent(context: Context, accountId: String): List<RecentGame> =
    decodeHistory(context.getSharedPreferences("recentGames", Context.MODE_PRIVATE)
        .getString(accountCacheKey(accountId), null))

internal fun loadRecent(context: Context, accountId: String): HistoryResult {
    val cache = context.getSharedPreferences("recentGames", Context.MODE_PRIVATE)
    val key = accountCacheKey(accountId)
    fun sameAccount() = PsnAccountStore(context).accountId == accountId
    return try {
        if (!sameAccount()) return HistoryResult(emptyList(), "PSN account changed")
        val games = fetchRecent(context)
        if (!sameAccount()) return HistoryResult(emptyList(), "PSN account changed")
        cache.edit().putString(key, encodeHistory(games)).apply()
        HistoryResult(games, if (games.isEmpty()) "PSN returned no recent games" else null)
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (e: Exception) {
        if (!runCatching { sameAccount() }.getOrDefault(false))
            return HistoryResult(emptyList(), "PSN account changed")
        val saved = decodeHistory(cache.getString(key, null))
        val reason = PsnHistory.classify(e)
        HistoryResult(saved, if (saved.isEmpty()) "PSN history unavailable ($reason)"
            else "Saved PSN history · refresh unavailable ($reason)")
    }
}

/** Only registered consoles' actual advertised running titles are supplied by MainScreen. */
@Synchronized
internal fun rememberLocalGames(context: Context, observed: List<RecentGame>): List<RecentGame> {
    val prefs = context.getSharedPreferences("recentLocallyDetected", Context.MODE_PRIVATE)
    val saved = decodeHistory(prefs.getString("games", null))
    val now = java.time.Instant.now().toString()
    val updates = observed.map { it.copy(date = now, locallyDetected = true) }
    val merged = RecentHistoryPolicy.merge(emptyList(), updates + saved)
    if (updates.isNotEmpty() && merged != saved) prefs.edit().putString("games", encodeHistory(merged)).apply()
    return merged
}

@Composable
internal fun RecentTile(game: RecentGame, routes: List<GameRoute>, modifier: Modifier, aliases: Map<String, String> = emptyMap()) {
    val playRoutes = routes.map { RecentPlayRoute(it.id, it.name, it.local, it.ps5) }
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("gameRoutes", 0)
    val tv = rememberTelevision()
    val preferenceKey = RecentHistoryPolicy.displayPreferenceKey(game)
    var preferred by remember(preferenceKey) { mutableStateOf(prefs.getString(preferenceKey,
        prefs.getString(game.key, prefs.getString(game.nameKey, prefs.getString(game.name, null))))) }
    val canonicalPreferred = preferred?.let { aliases[it] ?: it }
    val resolved = RecentPlayPolicy.resolve(game.ps5, game.lastConsole, canonicalPreferred, playRoutes)
    val selected = resolved?.let { pick -> routes.find { it.id == pick.id } }
    val artContext = androidx.compose.ui.platform.LocalContext.current
    val art by produceState<android.graphics.Bitmap?>(null, game.image) {
        value = null
        value = withContext(Dispatchers.IO) { CoverArtCache.get(artContext, game.image) }
    }
    val played = RecentHistoryPolicy.relativePlayed(game.date)
    Column(modifier.padding(if(tv) 8.dp else 5.dp)) {
        // Cover and numbered routes are separate focus targets. Never intercept a child's OK.
        Box(Modifier.fillMaxWidth()
            .then(if(tv) Modifier.heightIn(max = 190.dp).aspectRatio(1.45f) else Modifier.aspectRatio(1f))
            .dpadTarget(RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .tvActivate(enabled = selected != null) {
                com.hdrdualcontroller.app.stream.PendingGameLaunch.key = game.key
                selected?.connect?.invoke()
            }
            .semantics { contentDescription = selected?.let { "Play " + game.name + " on " + it.name } ?: game.name },
            contentAlignment = Alignment.Center) {
            val cover = art
            if (cover != null) Image(cover.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = if(tv) ContentScale.Fit else ContentScale.Crop)
            else Text(game.name, Modifier.padding(12.dp), style = MaterialTheme.typography.titleLarge)
            if (selected != null) Box(Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White)
            }
        }
        Text(game.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 6.dp))
        if (selected != null) {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp)
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(10.dp)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                routes.forEachIndexed { index, route ->
                    val enabled = !game.ps5 || route.ps5
                    val picked = selected.id == route.id
                    Box(
                        Modifier.weight(1f).heightIn(min = if(tv) 48.dp else 36.dp)
                            .background(if(picked) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp))
                            .dpadTarget(RoundedCornerShape(10.dp))
                            .tvActivate(enabled = enabled) {
                                preferred = route.id
                                prefs.edit().putString(preferenceKey, route.id).putString(game.key, route.id).apply()
                            }
                            .semantics { this.selected = picked; contentDescription = "Console " + (index + 1) + ": " + route.name },
                        contentAlignment = Alignment.Center
                    ) {
                        Text((index + 1).toString(),
                            color = if(picked) MaterialTheme.colorScheme.onPrimary else if(enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                            style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 4.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (selected.local) Color(0xFF54E76A) else Color(0xFF4FE3E9)))
                Text(
                    listOfNotNull(
                        selected.name.trim().ifBlank { "Console" },
                        played.takeIf { it.isNotBlank() }
                    ).joinToString(" · "),
                    maxLines = 1,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (canonicalPreferred != null && selected.id != canonicalPreferred) Text("Preferred console unavailable", style = MaterialTheme.typography.labelSmall)
        } else Text("No compatible console")
    }
}
