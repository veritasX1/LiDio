package io.github.veritasx1.lidio

import io.github.veritasx1.lidio.i18n.tr
import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Card ad6de1a3 (Olaf: „neben all dem andere auch bei spotify oder deezer anmelden … mit dem Hinweis, dass der Datenfluss … in
 *  der Verantwortung des Nutzers ist“): signing in at Spotify with the user's own app (its client id, in the settings), the way
 *  Spotify asks apps to – Authorization Code with PKCE, no secret needed. Spotify sends the browser back to lidio://spotify; the
 *  tokens are kept sealed on the phone (Vault). With them the own playlists – private ones too – show under Playlists. */
object SpotifyLogin {
    const val REDIRECT = "lidio://spotify"
    private const val SCOPE = "playlist-read-private playlist-read-collaborative"
    private fun prefs(context: Context) = context.getSharedPreferences("spotify-anmeldung", Context.MODE_PRIVATE)

    /** RFC 7636: the challenge to a verifier (S256). */
    fun challenge(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    private fun newVerifier(): String = ByteArray(48).also { SecureRandom().nextBytes(it) }.let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    /** The page to open in the browser; the verifier waits on the phone for Spotify's answer. */
    fun start(context: Context, clientId: String, accounts: String = "https://accounts.spotify.com"): Uri {
        val verifier = newVerifier()
        prefs(context).edit().putString("verifier", verifier).putString("client", clientId).apply()
        return Uri.parse("$accounts/authorize").buildUpon()
            .appendQueryParameter("client_id", clientId).appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT).appendQueryParameter("scope", SCOPE)
            .appendQueryParameter("code_challenge_method", "S256").appendQueryParameter("code_challenge", challenge(verifier)).build()
    }

    fun isAnswer(uri: Uri?): Boolean = uri?.scheme == "lidio" && uri.host == "spotify"

    /** Spotify's answer (lidio://spotify?code=… or ?error=…): exchanged for the tokens (blocking). */
    fun finish(context: Context, uri: Uri, accounts: String = "https://accounts.spotify.com") {
        uri.getQueryParameter("error")?.let { throw ServerError(tr("Spotify: Anmeldung abgebrochen ({why}).", "why" to it)) }
        val code = uri.getQueryParameter("code") ?: throw ServerError(tr("Spotify hat keinen Code geschickt."))
        val p = prefs(context)
        val verifier = p.getString("verifier", null) ?: throw ServerError(tr("Die Anmeldung bei Spotify ist abgelaufen – bitte neu starten."))
        val client = p.getString("client", "") ?: ""
        val reply = JSONObject(Http.form("$accounts/api/token", "grant_type=authorization_code&code=${Http.encode(code)}&redirect_uri=${Http.encode(REDIRECT)}" +
            "&client_id=${Http.encode(client)}&code_verifier=${Http.encode(verifier)}"))
        keep(context, reply)
        p.edit().remove("verifier").apply()
    }

    private fun keep(context: Context, reply: JSONObject) {
        val access = reply.optString("access_token").ifEmpty { throw ServerError(tr("Spotify hat die Anmeldung abgelehnt.")) }
        val e = prefs(context).edit().putString("zugang", Vault.seal(access))
            .putLong("bis", System.currentTimeMillis() + reply.optLong("expires_in", 3600) * 1000 - 60_000)
        reply.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { e.putString("erneuern", Vault.seal(it)) }
        e.apply()
    }

    fun signedIn(context: Context) = prefs(context).getString("erneuern", null) != null || prefs(context).getString("zugang", null) != null

    fun signOut(context: Context) = prefs(context).edit().clear().apply()

    /** A valid access token – renewed with the refresh token when it ran out (blocking); null when not signed in. */
    fun token(context: Context, accounts: String = "https://accounts.spotify.com"): String? {
        val p = prefs(context)
        val access = p.getString("zugang", null)?.let { Vault.open(it) }
        if (access != null && System.currentTimeMillis() < p.getLong("bis", 0)) return access
        val refresh = p.getString("erneuern", null)?.let { Vault.open(it) } ?: return null
        val client = p.getString("client", "") ?: ""
        keep(context, JSONObject(Http.form("$accounts/api/token", "grant_type=refresh_token&refresh_token=${Http.encode(refresh)}&client_id=${Http.encode(client)}")))
        return p.getString("zugang", null)?.let { Vault.open(it) }
    }

    /** The own playlists (private ones too), up to 200. */
    fun myPlaylists(context: Context, api: String = "https://api.spotify.com"): List<RemoteList> {
        val bearer = token(context) ?: return emptyList()
        val out = mutableListOf<RemoteList>()
        var url: String? = "$api/v1/me/playlists?limit=50"
        var pages = 0
        while (url != null && pages++ < 4) {
            val page = JSONObject(Http.get(url, mapOf("Authorization" to "Bearer $bearer")))
            page.optJSONArray("items").objects().forEach { p ->
                out += RemoteList(Source.Spotify, p.optString("id"), p.optString("name"), p.optJSONObject("owner")?.optString("display_name") ?: "",
                    p.optJSONObject("tracks")?.optInt("total") ?: 0, p.optJSONArray("images")?.optJSONObject(0)?.str("url"))
            }
            url = page.str("next")
        }
        return out
    }

    /** A playlist's titles with the user's token – also private ones (blocking); null when not signed in. */
    fun tracks(context: Context, id: String, api: String = "https://api.spotify.com"): List<Wanted>? {
        val bearer = token(context) ?: return null
        val out = mutableListOf<Wanted>()
        var url: String? = "$api/v1/playlists/${Http.encode(id)}/tracks?limit=100&fields=" + Http.encode("items(track(name,duration_ms,artists(name),album(name,images))),next")
        var pages = 0
        while (url != null && pages++ < 20) {
            val page = JSONObject(Http.get(url, mapOf("Authorization" to "Bearer $bearer")))
            page.optJSONArray("items").objects().mapNotNull { it.optJSONObject("track") }.forEach { t ->
                out += Wanted(t.optString("name"), t.optJSONArray("artists")?.optJSONObject(0)?.optString("name") ?: "",
                    t.optJSONObject("album")?.optString("name") ?: "", t.optInt("duration_ms") / 1000,
                    t.optJSONObject("album")?.optJSONArray("images")?.optJSONObject(0)?.str("url"))
            }
            url = page.str("next")
        }
        return out
    }
}
