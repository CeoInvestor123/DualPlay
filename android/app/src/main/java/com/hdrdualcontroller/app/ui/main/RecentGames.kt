package com.hdrdualcontroller.app.ui.main

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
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
import com.hdrdualcontroller.app.psn.PsnRemote
import com.hdrdualcontroller.app.ui.dpadTarget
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

private class HistoryHttpException(val code: Int) : Exception("HTTP " + code)

private fun fetchRecent(context: Context, accountId: String): List<RecentGame> {
    val bytes = android.util.Base64.decode(accountId, android.util.Base64.DEFAULT)
    require(bytes.size == 8)
    val account = java.lang.Long.toUnsignedString(java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).long)
    val url = URL("https://m.np.playstation.net/api/gamelist/v2/users/$account/titles?categories=ps4_game,ps5_native_game&limit=24&offset=0")
    val rows = getUrl(url, PsnRemote.validToken(context)) {
        JSONObject(it.bufferedReader().readText()).getJSONArray("titles")
    }
    return (0 until rows.length()).mapNotNull { i ->
        val row = rows.optJSONObject(i) ?: return@mapNotNull null
        val platform = row.optString("category") + row.optString("platform") + row.optString("titleId")
        val name = row.optString("name").ifBlank { row.optString("titleName") }.trim()
        if (name.isBlank()) null else RecentGame(name,
            row.optString("imageUrl").ifBlank { row.optString("titleImageUrl") },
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
            row.optString("date"), row.optString("titleId"), row.optBoolean("local"))
            .takeIf { it.name.isNotBlank() }
    }
}.getOrDefault(emptyList())

private fun encodeHistory(games: List<RecentGame>): String = JSONArray().apply {
    games.forEach { game ->
        put(JSONObject().put("name", game.name).put("image", game.image).put("ps5", game.ps5)
            .put("date", game.date).put("titleId", game.titleId).put("local", game.locallyDetected))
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
        val games = fetchRecent(context, accountId)
        if (!sameAccount()) return HistoryResult(emptyList(), "PSN account changed")
        cache.edit().putString(key, encodeHistory(games)).apply()
        HistoryResult(games, if (games.isEmpty()) "PSN returned no recent games" else null)
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (e: Exception) {
        if (!runCatching { sameAccount() }.getOrDefault(false))
            return HistoryResult(emptyList(), "PSN account changed")
        val saved = decodeHistory(cache.getString(key, null))
        val reason = if (e is HistoryHttpException) "HTTP " + e.code else "connection or response unavailable"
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
internal fun RecentTile(game: RecentGame, routes: List<GameRoute>, modifier: Modifier) {
    val choices = routes.filter { !game.ps5 || it.ps5 }
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("gameRoutes", 0)
    var preferred by remember(game.nameKey, game.key) { mutableStateOf(prefs.getString(game.nameKey, prefs.getString(game.key, prefs.getString(game.name, null)))) }
    val selected = choices.find { it.id == preferred } ?: choices.firstOrNull()
    val art by produceState<android.graphics.Bitmap?>(null, game.image) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                val url = URL(game.image)
                require(url.protocol == "https" && (url.host.endsWith(".playstation.com") ||
                    url.host.endsWith(".playstation.net") || url.host.endsWith(".sonyentertainmentnetwork.com")))
                getUrl(url, null) { stream ->
                    BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = 2 })
                }
            }.getOrNull()
        }
    }
    Column(modifier.padding(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            val cover = art
            if (cover != null) Image(cover.asImageBitmap(), game.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text(game.name, Modifier.padding(12.dp), style = MaterialTheme.typography.titleLarge)
            if (selected != null) IconButton(onClick = selected.connect,
                modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.72f)).dpadTarget(CircleShape)) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Connect to " + selected.name, tint = Color.White)
            }
        }
        Text(game.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        if (game.locallyDetected) Text("Detected on local console", style = MaterialTheme.typography.labelSmall)
    
        if (selected != null) {
            routes.chunked(3).forEach { chunk ->
                Row(Modifier.fillMaxWidth()) {
                    chunk.forEach { route ->
                        FilterChip(selected = selected.id == route.id, enabled = route in choices, onClick = {
                            preferred = route.id
                            prefs.edit().putString(game.nameKey, route.id).apply()
                        }, label = { Text((routes.indexOf(route) + 1).toString()) }, modifier = Modifier.weight(1f).dpadTarget())
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (selected.local) Color(0xFF54E76A) else Color(0xFF4FE3E9)))
                Text(selected.name + if (selected.local) " · Local" else " · Remote", maxLines = 2)
            }
            if (preferred != null && selected.id != preferred) Text("Preferred console unavailable", style = MaterialTheme.typography.labelSmall)
            if (preferred != null) TextButton(onClick = {
                preferred = null
                prefs.edit().remove(game.nameKey).remove(game.key).remove(game.name).apply()
            }) { Text("Auto · local first") }
        } else Text("No compatible console")
    }
}
