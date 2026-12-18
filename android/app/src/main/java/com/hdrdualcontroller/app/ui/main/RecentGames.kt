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
import com.hdrdualcontroller.app.psn.PsnAccountStore
import org.json.JSONArray
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal data class RecentGame(val name: String, val image: String, val ps5: Boolean, val date: String, val titleId: String = "") {
    val key: String get() = titleId.ifBlank { name.lowercase() + if (ps5) ":ps5" else ":ps4" }
}
internal class GameRoute(val id: String, val name: String, val local: Boolean, val ps5: Boolean, val connect: () -> Unit)

private fun <T> getUrl(url: URL, token: String?, read: (java.io.InputStream) -> T): T {
    val conn = url.openConnection() as HttpsURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 5000
        conn.readTimeout = 6000
        if (token != null) conn.setRequestProperty("Authorization", "Bearer " + token)
        check(conn.responseCode == 200)
        return conn.inputStream.use(read)
    } finally { conn.disconnect() }
}

internal fun fetchRecent(context: Context): List<RecentGame> {
    val account = java.lang.Long.toUnsignedString(java.nio.ByteBuffer.wrap(PsnRemote.accountIdBytes(context)).order(java.nio.ByteOrder.LITTLE_ENDIAN).long)
    val url = URL("https://m.np.playstation.net/api/gamelist/v2/users/$account/titles?categories=ps4_game,ps5_native_game&limit=24&offset=0")
    val rows = getUrl(url, PsnRemote.validToken(context)) {
        JSONObject(it.bufferedReader().readText()).getJSONArray("titles")
    }
    return (0 until rows.length()).mapNotNull { i ->
        val row = rows.getJSONObject(i)
        val platform = row.optString("category") + row.optString("platform") + row.optString("titleId")
        val name = row.optString("name").trim()
        if (name.isBlank()) null else RecentGame(name,
            row.optString("imageUrl").ifBlank { row.optString("titleImageUrl") },
            platform.contains("PS5", true) || platform.contains("PPSA"), row.optString("lastPlayedDateTime"), row.optString("titleId"))
    }.sortedByDescending { it.date }.distinctBy { it.key }.take(12)
}

// Only cache actual PSN history for the active signed-in account. No tokens, invented
// games or assumptions about game installation or launch capabilities are stored.
internal fun loadRecent(context: Context): Pair<List<RecentGame>, Boolean> {
    val account = runCatching { PsnAccountStore(context).accountId }.getOrNull() ?: return emptyList<RecentGame>() to false
    val key = MessageDigest.getInstance("SHA-256").digest(account.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    val cache = context.getSharedPreferences("recentGames", Context.MODE_PRIVATE)
    return try {
        val games = fetchRecent(context)
        val rows = JSONArray()
        games.forEach { game ->
            rows.put(JSONObject().put("name", game.name).put("image", game.image).put("ps5", game.ps5)
                .put("date", game.date).put("titleId", game.titleId))
        }
        cache.edit().putString(key, rows.toString()).apply()
        games to false
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: Exception) {
        val saved = runCatching {
            val rows = JSONArray(cache.getString(key, "[]") ?: "[]")
            (0 until minOf(rows.length(), 12)).map { i ->
                val row = rows.getJSONObject(i)
                RecentGame(row.getString("name"), row.optString("image"), row.optBoolean("ps5"),
                    row.optString("date"), row.optString("titleId"))
            }.filter { it.name.isNotBlank() }
        }.getOrDefault(emptyList())
        saved to true
    }
}

@Composable
internal fun RecentTile(game: RecentGame, routes: List<GameRoute>, modifier: Modifier) {
    val choices = routes.filter { !game.ps5 || it.ps5 }
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("gameRoutes", 0)
    var preferred by remember(game.key) { mutableStateOf(prefs.getString(game.key, prefs.getString(game.name, null))) }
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
                modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.72f))) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Connect to " + selected.name, tint = Color.White)
            }
        }
        Text(game.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
    
        if (selected != null) {
            routes.chunked(3).forEach { chunk ->
                Row(Modifier.fillMaxWidth()) {
                    chunk.forEach { route ->
                        FilterChip(selected = selected.id == route.id, enabled = route in choices, onClick = {
                            preferred = route.id
                            prefs.edit().putString(game.key, route.id).apply()
                        }, label = { Text((routes.indexOf(route) + 1).toString()) }, modifier = Modifier.weight(1f))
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
                prefs.edit().remove(game.key).remove(game.name).apply()
            }) { Text("Auto · local first") }
        } else Text("No compatible console")
    }
}
