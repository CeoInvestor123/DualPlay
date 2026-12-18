package com.hdrdualcontroller.app.ui.main

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal data class RecentGame(val name: String, val image: String, val ps5: Boolean, val date: String)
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
            platform.contains("PS5", true) || platform.contains("PPSA"), row.optString("lastPlayedDateTime"))
    }.sortedByDescending { it.date }.distinctBy { it.name.lowercase() }.take(12)
}

@Composable
internal fun RecentTile(game: RecentGame, routes: List<GameRoute>, modifier: Modifier) {
    val choices = routes.filter { !game.ps5 || it.ps5 }
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("gameRoutes", 0)
    var preferred by remember(game.name) { mutableStateOf(prefs.getString(game.name, null)) }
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
        }
        Text(game.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        if (game.date.length >= 10) Text(game.date.take(10), style = MaterialTheme.typography.labelSmall)
        if (selected != null) {
            choices.chunked(3).forEachIndexed { row, chunk ->
                Row(Modifier.fillMaxWidth()) {
                    chunk.forEachIndexed { index, route ->
                        FilterChip(selected = selected.id == route.id, onClick = {
                            preferred = route.id
                            prefs.edit().putString(game.name, route.id).apply()
                        }, label = { Text((row * 3 + index + 1).toString()) }, modifier = Modifier.weight(1f))
                    }
                }
            }
            Text(selected.name + if (selected.local) " · Local" else " · Remote", maxLines = 2)
            Button(onClick = selected.connect, modifier = Modifier.fillMaxWidth()) { Text("Connect") }
            if (preferred != null) TextButton(onClick = {
                preferred = null
                prefs.edit().remove(game.name).apply()
            }) { Text("Auto · local first") }
        } else Text("No compatible console")
    }
}
