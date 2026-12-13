package com.astr.museaccountmanager

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.database.sqlite.SQLiteOpenHelper
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.UUID
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private const val VERIFIER_PLAIN = "muse-account-manager-android-v1"
private const val MUSE_URL = "https://muse.ai"

data class Account(
    val id: String,
    val label: String,
    val displayName: String,
    val emailMasked: String,
    val groupName: String?,
    val profileName: String,
    val sessionStatus: String,
    val lastActive: Long?,
    val isActive: Boolean,
    val muted: Boolean = false,
    val unreadCount: Int = 0,
    val repliesToday: Int = 0,
    val lastOpened: Long? = null,
    val detectedName: String? = null,
)

data class AccountGroup(val id: String, val name: String)
data class LogEntry(val message: String, val created: Long)
data class ChatEntry(val id: Long, val label: String, val chatId: String, val kind: String, val allowSend: Boolean, val createdAt: Long)
data class BridgeRequest(val id: Long, val correlationId: String, val action: String, val chatRef: String, val payload: String, val status: String, val createdAt: Long)
data class JobEntry(val id: Long, val kind: String, val prompt: String, val accountLabel: String, val status: String, val createdAt: Long)
data class ApiKeyEntry(val id: Long, val name: String, val scope: String, val createdAt: Long, val revoked: Boolean)
data class ConnectedApp(val id: Long, val name: String, val createdAt: Long, val revoked: Boolean)

object CryptoBox {
    fun randomSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    fun decode(value: String): ByteArray = Base64.decode(value, Base64.NO_WRAP)

    private fun key(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 120_000, 256)
        val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(encoded, "AES")
    }

    fun encrypt(passphrase: String, salt: ByteArray, plain: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(passphrase, salt), GCMParameterSpec(128, iv))
        return encode(iv) + "." + encode(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    fun decrypt(passphrase: String, salt: ByteArray, packed: String): String {
        val parts = packed.split(".", limit = 2)
        require(parts.size == 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(passphrase, salt), GCMParameterSpec(128, decode(parts[0])))
        return cipher.doFinal(decode(parts[1])).toString(Charsets.UTF_8)
    }
}

class AccountDb(context: Context) : SQLiteOpenHelper(context, "muse-account-manager.db", null, 5) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE accounts(id TEXT PRIMARY KEY,label TEXT NOT NULL UNIQUE COLLATE NOCASE,display_name TEXT NOT NULL,email_masked TEXT NOT NULL,email_cipher TEXT,group_id TEXT,notes_cipher TEXT,profile_name TEXT NOT NULL UNIQUE,session_status TEXT NOT NULL,last_active INTEGER,created INTEGER NOT NULL,muted INTEGER NOT NULL DEFAULT 0,unread_count INTEGER NOT NULL DEFAULT 0,replies_today INTEGER NOT NULL DEFAULT 0,replies_date TEXT,last_opened INTEGER,detected_name TEXT)")
        db.execSQL("CREATE TABLE account_groups(id TEXT PRIMARY KEY,name TEXT NOT NULL UNIQUE COLLATE NOCASE)")
        db.execSQL("CREATE TABLE activity_logs(id TEXT PRIMARY KEY,account_id TEXT,message TEXT NOT NULL,created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE settings(key TEXT PRIMARY KEY,value TEXT NOT NULL)")
        db.execSQL("CREATE TABLE chat_directory(id INTEGER PRIMARY KEY AUTOINCREMENT,label TEXT NOT NULL,chat_id TEXT NOT NULL UNIQUE,kind TEXT NOT NULL,allow_send INTEGER NOT NULL,created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE bridge_requests(id INTEGER PRIMARY KEY AUTOINCREMENT,correlation_id TEXT NOT NULL UNIQUE,action TEXT NOT NULL,chat_ref TEXT NOT NULL,payload TEXT NOT NULL,status TEXT NOT NULL,created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE jobs(id INTEGER PRIMARY KEY AUTOINCREMENT,kind TEXT NOT NULL,prompt TEXT NOT NULL,account_label TEXT NOT NULL,status TEXT NOT NULL,created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE api_keys(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,key_hash TEXT NOT NULL,scope TEXT NOT NULL,created INTEGER NOT NULL,revoked INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE connected_apps(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,created INTEGER NOT NULL,revoked INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        addColumnIfMissing(db, "accounts", "muted", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "accounts", "unread_count", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "accounts", "replies_today", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "accounts", "replies_date", "TEXT")
        addColumnIfMissing(db, "accounts", "last_opened", "INTEGER")
        addColumnIfMissing(db, "accounts", "detected_name", "TEXT")
        db.execSQL("CREATE TABLE IF NOT EXISTS chat_directory(id INTEGER PRIMARY KEY AUTOINCREMENT,label TEXT NOT NULL,chat_id TEXT NOT NULL UNIQUE,kind TEXT NOT NULL,allow_send INTEGER NOT NULL,created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS bridge_requests(id INTEGER PRIMARY KEY AUTOINCREMENT,correlation_id TEXT NOT NULL UNIQUE,action TEXT NOT NULL,chat_ref TEXT NOT NULL,payload TEXT NOT NULL,status TEXT NOT NULL,created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS jobs(id INTEGER PRIMARY KEY AUTOINCREMENT,kind TEXT NOT NULL,prompt TEXT NOT NULL,account_label TEXT NOT NULL,status TEXT NOT NULL,created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS api_keys(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,key_hash TEXT NOT NULL,scope TEXT NOT NULL,created INTEGER NOT NULL,revoked INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS connected_apps(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,created INTEGER NOT NULL,revoked INTEGER NOT NULL)")
    }

    private fun addColumnIfMissing(db: SQLiteDatabase, table: String, column: String, definition: String) {
        val exists = db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == column) found = true
            }
            found
        }
        if (!exists) db.execSQL("ALTER TABLE $table ADD COLUMN $column $definition")
    }

    private fun todayString(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun setting(key: String): String? = readableDatabase.query("settings", arrayOf("value"), "key=?", arrayOf(key), null, null, null).use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    fun setSetting(key: String, value: String) {
        writableDatabase.insertWithOnConflict("settings", null, ContentValues().apply {
            put("key", key); put("value", value)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun activeId(): String? = setting("active_account_id")

    fun setActive(id: String?) {
        if (id == null) writableDatabase.delete("settings", "key=?", arrayOf("active_account_id")) else setSetting("active_account_id", id)
    }

    fun gatewayBaseUrl(): String = setting("gateway_base_url") ?: "http://127.0.0.1:18787/v1"

    fun gatewayModelFor(accountId: String?): String =
        (accountId?.let { setting("gateway_model_for_$it") } ?: setting("gateway_model") ?: "faza-chat")

    fun saveGatewayConfig(baseUrl: String, accountId: String?, model: String, apiKey: String, passphrase: String) {
        setSetting("gateway_base_url", baseUrl.trim().trimEnd('/'))
        setSetting("gateway_model", model.trim().ifEmpty { "faza-chat" })
        if (accountId != null) setSetting("gateway_model_for_$accountId", model.trim().ifEmpty { "faza-chat" })
        if (apiKey.isNotBlank()) {
            val salt = CryptoBox.decode(requireNotNull(setting("vault_salt")))
            setSetting("gateway_api_key_cipher", CryptoBox.encrypt(passphrase, salt, apiKey.trim()))
        }
        log(accountId, "Faza Gateway config disimpan")
    }

    fun clearGatewayApiKey() {
        writableDatabase.delete("settings", "key=?", arrayOf("gateway_api_key_cipher"))
        log(null, "API key Faza Gateway dihapus")
    }

    fun gatewayApiKey(passphrase: String): String? {
        val cipher = setting("gateway_api_key_cipher") ?: return null
        val salt = setting("vault_salt")?.let { CryptoBox.decode(it) } ?: return null
        return runCatching { CryptoBox.decrypt(passphrase, salt, cipher) }.getOrNull()
    }

    fun hasGatewayApiKey(): Boolean = setting("gateway_api_key_cipher") != null

    fun groups(): List<AccountGroup> = readableDatabase.query("account_groups", arrayOf("id", "name"), null, null, null, null, "name COLLATE NOCASE").use { cursor ->
        buildList { while (cursor.moveToNext()) add(AccountGroup(cursor.getString(0), cursor.getString(1))) }
    }

    fun ensureGroup(name: String): String? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        groups().firstOrNull { it.name.equals(clean, ignoreCase = true) }?.let { return it.id }
        val id = UUID.randomUUID().toString()
        writableDatabase.insert("account_groups", null, ContentValues().apply { put("id", id); put("name", clean) })
        log(null, "Grup dibuat: $clean")
        return id
    }

    fun accounts(): List<Account> {
        val groupNames = groups().associate { it.id to it.name }
        val active = activeId()
        return readableDatabase.query("accounts", arrayOf("id", "label", "display_name", "email_masked", "group_id", "profile_name", "session_status", "last_active", "muted", "unread_count", "replies_today", "replies_date", "last_opened", "detected_name"), null, null, null, null, "label COLLATE NOCASE").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val repliesDate = if (cursor.isNull(11)) null else cursor.getString(11)
                    add(
                        Account(
                            id = id,
                            label = cursor.getString(1),
                            displayName = cursor.getString(2),
                            emailMasked = cursor.getString(3),
                            groupName = cursor.getString(4)?.let { groupNames[it] },
                            profileName = cursor.getString(5),
                            sessionStatus = cursor.getString(6),
                            lastActive = if (cursor.isNull(7)) null else cursor.getLong(7),
                            isActive = id == active,
                            muted = cursor.getInt(8) == 1,
                            unreadCount = cursor.getInt(9),
                            repliesToday = if (repliesDate == todayString()) cursor.getInt(10) else 0,
                            lastOpened = if (cursor.isNull(12)) null else cursor.getLong(12),
                            detectedName = if (cursor.isNull(13)) null else cursor.getString(13),
                        ),
                    )
                }
            }
        }
    }

    fun addAccount(label: String, displayName: String, email: String, groupName: String, notes: String, passphrase: String) {
        val salt = CryptoBox.decode(requireNotNull(setting("vault_salt")))
        val id = UUID.randomUUID().toString()
        val values = ContentValues().apply {
            put("id", id)
            put("label", label.trim())
            put("display_name", displayName.trim().ifEmpty { label.trim() })
            put("email_masked", maskEmail(email))
            put("email_cipher", if (email.isBlank()) null else CryptoBox.encrypt(passphrase, salt, email.trim()))
            put("group_id", ensureGroup(groupName))
            put("notes_cipher", if (notes.isBlank()) null else CryptoBox.encrypt(passphrase, salt, notes.trim()))
            put("profile_name", "muse_" + id.replace("-", ""))
            put("session_status", "not_logged_in")
            put("created", System.currentTimeMillis())
        }
        writableDatabase.insertOrThrow("accounts", null, values)
        if (activeId() == null) setActive(id)
        log(id, "Akun ditambahkan: ${label.trim()}")
    }

    fun setSession(id: String, status: String) {
        writableDatabase.update("accounts", ContentValues().apply {
            put("session_status", status)
            put("last_active", System.currentTimeMillis())
        }, "id=?", arrayOf(id))
        log(id, "Status sesi: $status")
    }

    fun setMuted(id: String, muted: Boolean) {
        writableDatabase.update("accounts", ContentValues().apply { put("muted", if (muted) 1 else 0) }, "id=?", arrayOf(id))
        log(id, if (muted) "Notifikasi akun dibisukan" else "Notifikasi akun diaktifkan")
    }

    fun markOpened(id: String) {
        val now = System.currentTimeMillis()
        writableDatabase.update("accounts", ContentValues().apply {
            put("last_opened", now)
            put("last_active", now)
            put("unread_count", 0)
        }, "id=?", arrayOf(id))
    }

    fun setDetectedName(profileName: String, title: String?) {
        val clean = title?.trim()?.replace(Regex("\\s+"), " ")?.take(60).orEmpty()
        val generic = setOf("muse", "muse.ai", "login", "sign in", "masuk", "new chat", "chat baru", "home", "beranda")
        if (clean.isEmpty() || clean.lowercase() in generic) return
        writableDatabase.update("accounts", ContentValues().apply { put("detected_name", clean) }, "profile_name=?", arrayOf(profileName))
    }

    fun recordReplyFinished(profileName: String, visible: Boolean): Account? {
        val row = readableDatabase.query("accounts", arrayOf("id", "unread_count", "replies_today", "replies_date"), "profile_name=?", arrayOf(profileName), null, null, null).use { cursor ->
            if (!cursor.moveToFirst()) return null
            Triple(cursor.getString(0), cursor.getInt(1), cursor.getInt(2) to if (cursor.isNull(3)) null else cursor.getString(3))
        }
        val today = todayString()
        val repliesToday = if (row.third.second == today) row.third.first + 1 else 1
        writableDatabase.update("accounts", ContentValues().apply {
            put("replies_today", repliesToday)
            put("replies_date", today)
            put("unread_count", if (visible) row.second else row.second + 1)
            put("last_active", System.currentTimeMillis())
        }, "id=?", arrayOf(row.first))
        log(row.first, "Balasan Muse selesai terdeteksi")
        return accounts().firstOrNull { it.profileName == profileName }
    }

    fun deleteAccount(account: Account) {
        writableDatabase.delete("accounts", "id=?", arrayOf(account.id))
        if (activeId() == account.id) setActive(accounts().firstOrNull()?.id)
        log(null, "Akun dihapus: ${account.label}")
    }

    fun log(accountId: String?, message: String) {
        writableDatabase.insert("activity_logs", null, ContentValues().apply {
            put("id", UUID.randomUUID().toString()); put("account_id", accountId); put("message", message); put("created", System.currentTimeMillis())
        })
    }

    fun logs(): List<LogEntry> = readableDatabase.query("activity_logs", arrayOf("message", "created"), null, null, null, null, "created DESC", "80").use { cursor ->
        buildList { while (cursor.moveToNext()) add(LogEntry(cursor.getString(0), cursor.getLong(1))) }
    }

    fun chats(): List<ChatEntry> = readableDatabase.query("chat_directory", arrayOf("id", "label", "chat_id", "kind", "allow_send", "created"), null, null, null, null, "created DESC").use { cursor ->
        buildList { while (cursor.moveToNext()) add(ChatEntry(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getInt(4) == 1, cursor.getLong(5))) }
    }

    fun addChat(label: String, chatId: String, kind: String, allowSend: Boolean): Long {
        val id = writableDatabase.insert("chat_directory", null, ContentValues().apply {
            put("label", label.trim()); put("chat_id", chatId.trim()); put("kind", kind); put("allow_send", if (allowSend) 1 else 0); put("created", System.currentTimeMillis())
        })
        if (id > 0) log(null, "Chat directory ditambah: ${label.trim()} ($kind)")
        return id
    }

    fun deleteChat(id: Long) {
        writableDatabase.delete("chat_directory", "id=?", arrayOf(id.toString()))
        log(null, "Chat directory dihapus")
    }

    fun bridgeRequests(): List<BridgeRequest> = readableDatabase.query("bridge_requests", arrayOf("id", "correlation_id", "action", "chat_ref", "payload", "status", "created"), null, null, null, null, "created DESC").use { cursor ->
        buildList { while (cursor.moveToNext()) add(BridgeRequest(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getString(5), cursor.getLong(6))) }
    }

    fun addBridgeRequest(action: String, chatRef: String, payload: String): String {
        val correlation = UUID.randomUUID().toString()
        writableDatabase.insert("bridge_requests", null, ContentValues().apply {
            put("correlation_id", correlation); put("action", action); put("chat_ref", chatRef.trim()); put("payload", payload.trim()); put("status", "queued"); put("created", System.currentTimeMillis())
        })
        log(null, "Bridge request queued: $action -> ${chatRef.trim()}")
        return correlation
    }

    fun deleteBridgeRequest(id: Long) {
        writableDatabase.delete("bridge_requests", "id=?", arrayOf(id.toString()))
        log(null, "Bridge request dihapus")
    }

    fun exportDirectoryJson(): String {
        val array = JSONArray()
        chats().forEach { chat ->
            array.put(JSONObject().apply {
                put("label", chat.label); put("chat_id", chat.chatId); put("kind", chat.kind); put("allow_send", chat.allowSend)
            })
        }
        return JSONObject().apply { put("version", 1); put("chats", array) }.toString(2)
    }

    fun importDirectoryJson(text: String): Int {
        val root = JSONObject(text)
        val array = root.optJSONArray("chats") ?: JSONArray(text)
        var imported = 0
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val label = item.optString("label").trim()
            val chatId = item.optString("chat_id").trim()
            if (label.isNotEmpty() && chatId.length >= 8) {
                if (addChat(label, chatId, item.optString("kind", "side"), item.optBoolean("allow_send", false)) > 0) imported++
            }
        }
        log(null, "Registry import: $imported chat")
        return imported
    }

    fun jobs(): List<JobEntry> = readableDatabase.query("jobs", arrayOf("id", "kind", "prompt", "account_label", "status", "created"), null, null, null, null, "created DESC").use { cursor ->
        buildList { while (cursor.moveToNext()) add(JobEntry(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getLong(5))) }
    }

    fun addJob(kind: String, prompt: String, accountLabel: String) {
        writableDatabase.insert("jobs", null, ContentValues().apply {
            put("kind", kind); put("prompt", prompt.trim()); put("account_label", accountLabel); put("status", "queued"); put("created", System.currentTimeMillis())
        })
        log(null, "Job queued: $kind untuk $accountLabel")
    }

    fun setJobStatus(id: Long, status: String) {
        writableDatabase.update("jobs", ContentValues().apply { put("status", status) }, "id=?", arrayOf(id.toString()))
        log(null, "Job #$id -> $status")
    }

    fun deleteJob(id: Long) {
        writableDatabase.delete("jobs", "id=?", arrayOf(id.toString()))
        log(null, "Job #$id dihapus")
    }

    fun apiKeys(): List<ApiKeyEntry> = readableDatabase.query("api_keys", arrayOf("id", "name", "scope", "created", "revoked"), null, null, null, null, "created DESC").use { cursor ->
        buildList { while (cursor.moveToNext()) add(ApiKeyEntry(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getLong(3), cursor.getInt(4) == 1)) }
    }

    fun createApiKey(name: String, scope: String): String {
        val raw = "msk_" + UUID.randomUUID().toString().replace("-", "")
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
        writableDatabase.insert("api_keys", null, ContentValues().apply {
            put("name", name.trim()); put("key_hash", hash); put("scope", scope); put("created", System.currentTimeMillis()); put("revoked", 0)
        })
        log(null, "API key dibuat: ${name.trim()} ($scope)")
        return raw
    }

    fun revokeApiKey(id: Long) {
        writableDatabase.update("api_keys", ContentValues().apply { put("revoked", 1) }, "id=?", arrayOf(id.toString()))
        log(null, "API key #$id dicabut")
    }

    fun connectedApps(): List<ConnectedApp> = readableDatabase.query("connected_apps", arrayOf("id", "name", "created", "revoked"), null, null, null, null, "created DESC").use { cursor ->
        buildList { while (cursor.moveToNext()) add(ConnectedApp(cursor.getLong(0), cursor.getString(1), cursor.getLong(2), cursor.getInt(3) == 1)) }
    }

    fun approveApp(name: String) {
        writableDatabase.insert("connected_apps", null, ContentValues().apply {
            put("name", name.trim()); put("created", System.currentTimeMillis()); put("revoked", 0)
        })
        log(null, "Agent disetujui: ${name.trim()}")
    }

    fun revokeApp(id: Long) {
        writableDatabase.update("connected_apps", ContentValues().apply { put("revoked", 1) }, "id=?", arrayOf(id.toString()))
        log(null, "Agent #$id dicabut")
    }
}

fun maskEmail(email: String): String {
    val clean = email.trim()
    if (clean.isEmpty()) return "tidak diisi"
    val parts = clean.split("@", limit = 2)
    if (parts.size != 2) return "***"
    val local = parts[0]
    val visible = if (local.length <= 2) local.take(1) else local.take(2)
    return "$visible***@${parts[1]}"
}

fun multiProfileSupported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = AccountDb(this)
        setContent { App(db) }
    }
}

private val NeonOrange = Color(0xFFFF7A18)
private val NeonAmber = Color(0xFFFFB020)
private val DeepBg = Color(0xFF05060F)
private val Panel = Color(0xFF101827)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFFA7B0C0)
private val Danger = Color(0xFFFF5C6C)
private val Success = Color(0xFF34D399)

private val AppTypography = Typography(
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, letterSpacing = (-0.6).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 21.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 0.4.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.8.sp),
)

@Composable
fun App(db: AccountDb) {
    val context = LocalContext.current
    var passphrase by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val vaultSalt = remember(refresh) { db.setting("vault_salt") }
    val accounts = remember(refresh) { db.accounts() }
    val groups = remember(refresh) { db.groups() }
    val logs = remember(refresh) { db.logs() }
    val chats = remember(refresh) { db.chats() }
    val bridgeRequests = remember(refresh) { db.bridgeRequests() }
    val jobs = remember(refresh) { db.jobs() }
    val apiKeys = remember(refresh) { db.apiKeys() }
    val connectedApps = remember(refresh) { db.connectedApps() }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = NeonOrange,
            onPrimary = Color(0xFF1B0E02),
            secondary = NeonAmber,
            background = DeepBg,
            surface = Panel,
            onBackground = TextPrimary,
            onSurface = TextPrimary,
            surfaceVariant = Color(0xFF1B2436),
            outline = Color.White.copy(alpha = 0.16f),
        ),
        typography = AppTypography,
    ) {
        NeonBackground {
            if (passphrase == null) {
                LockScreen(
                    hasVault = vaultSalt != null,
                    onSetup = { pass ->
                        val salt = CryptoBox.randomSalt()
                        db.setSetting("vault_salt", CryptoBox.encode(salt))
                        db.setSetting("vault_verifier", CryptoBox.encrypt(pass, salt, VERIFIER_PLAIN))
                        passphrase = pass
                        refresh++
                    },
                    onUnlock = { pass ->
                        val salt = vaultSalt?.let { CryptoBox.decode(it) }
                        val verifier = db.setting("vault_verifier")
                        val ok = salt != null && verifier != null && runCatching { CryptoBox.decrypt(pass, salt, verifier) == VERIFIER_PLAIN }.getOrDefault(false)
                        if (ok) passphrase = pass else Toast.makeText(context, "Passphrase salah", Toast.LENGTH_SHORT).show()
                    },
                )
            } else {
                var tab by remember { mutableStateOf(0) }
                Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                    AppHeader(accounts.firstOrNull { it.isActive }) { tab = 7 }
                    Box(modifier = Modifier.weight(1f)) {
                        when (tab) {
                            0 -> Dashboard(
                                accounts = accounts,
                                groups = groups,
                                logs = logs,
                                onAddAccount = { tab = 2 },
                                onOpen = { account -> openClaude(context, db, account) { refresh++ } },
                                onReload = { account -> openClaude(context, db, account, reload = true) { refresh++ } },
                                onToggleMute = { account -> db.setMuted(account.id, !account.muted); refresh++ },
                            )
                            1 -> AccountList(
                                accounts = accounts,
                                onAddAccount = { tab = 2 },
                                onOpen = { account -> openClaude(context, db, account) { refresh++ } },
                                onReload = { account -> openClaude(context, db, account, reload = true) { refresh++ } },
                                onToggleMute = { account -> db.setMuted(account.id, !account.muted); refresh++ },
                                onConfirm = { account -> db.setSession(account.id, "confirmed_by_user"); refresh++ },
                                onActive = { account -> db.setActive(account.id); db.log(account.id, "Akun aktif: ${account.label}"); refresh++ },
                                onRemoveSession = { account -> removeSession(context, db, account); refresh++ },
                                onDelete = { account -> removeSession(context, db, account, quiet = true); db.deleteAccount(account); refresh++ },
                            )
                            2 -> AddAccountForm { label, display, email, group, notes ->
                                runCatching { db.addAccount(label, display, email, group, notes, requireNotNull(passphrase)) }
                                    .onSuccess { Toast.makeText(context, "Akun ditambahkan", Toast.LENGTH_SHORT).show(); refresh++; tab = 1 }
                                    .onFailure { Toast.makeText(context, it.message ?: "Gagal tambah akun", Toast.LENGTH_LONG).show() }
                            }
                            3 -> GroupsScreen(groups) { name -> db.ensureGroup(name); refresh++ }
                            4 -> ChatScreen(db, chats, bridgeRequests) { refresh++ }
                            5 -> McpScreen(db, accounts, chats, bridgeRequests, jobs, apiKeys, connectedApps, logs, onOpenAccount = { account -> openClaude(context, db, account) { refresh++ } }) { refresh++ }
                            6 -> GatewayScreen(db, accounts, requireNotNull(passphrase)) { refresh++ }
                            else -> SecurityScreen(accounts, logs) { passphrase = null }
                        }
                    }
                    Text("Faza X TCP • by Astr", color = TextMuted.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp))
                    BottomNav(tab, accounts.sumOf { it.unreadCount }) { tab = it }
                }
            }
        }
    }
}

@Composable
fun NeonBackground(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF05060F), Color(0xFF0B1020), Color(0xFF170B12))),
        ),
    ) {
        Box(modifier = Modifier.offset(x = (-130).dp, y = (-170).dp).size(190.dp).clip(CircleShape).background(NeonOrange.copy(alpha = 0.10f)))
        Box(modifier = Modifier.align(Alignment.TopEnd).offset(x = 120.dp, y = (-40).dp).size(180.dp).clip(CircleShape).background(Color(0xFF7C3AED).copy(alpha = 0.10f)))
        Box(modifier = Modifier.align(Alignment.BottomStart).offset(x = (-110).dp, y = 120.dp).size(170.dp).clip(CircleShape).background(NeonAmber.copy(alpha = 0.06f)))
        content()
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier = modifier
            .shadow(20.dp, shape, clip = false)
            .clip(shape)
            .background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.105f), Color.White.copy(alpha = 0.045f))))
            .border(1.dp, Brush.linearGradient(listOf(NeonOrange.copy(alpha = 0.48f), Color.White.copy(alpha = 0.14f), NeonAmber.copy(alpha = 0.22f))), shape)
            .padding(18.dp),
    ) { content() }
}

@Composable
fun AppHeader(active: Account?, onSecurity: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier.size(54.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(NeonOrange, NeonAmber))),
            contentAlignment = Alignment.Center,
        ) { Text("M", color = Color(0xFF1B0E02), fontWeight = FontWeight.ExtraBold, fontSize = 28.sp) }
        Column(modifier = Modifier.weight(1f)) {
            Text("Muse", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Text(active?.let { "Aktif: ${it.label}" } ?: "Faza X TCP • Account Control Center", color = TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(modifier = Modifier.clickable { onSecurity() }) { StatusPill("AMAN", NeonOrange) }
    }
}

@Composable
fun BottomNav(selected: Int, unreadCount: Int, onSelect: (Int) -> Unit) {
    val items = listOf("Home", "Akun", "Tambah", "Grup", "Chat", "MCP", "Gate")
    Box(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 14.dp, top = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Color(0xFF0D1424).copy(alpha = 0.94f)).border(1.dp, NeonOrange.copy(alpha = 0.28f), RoundedCornerShape(28.dp)).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEachIndexed { index, label ->
                val active = selected == index
                Box(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(22.dp))
                        .background(if (active) Brush.linearGradient(listOf(NeonOrange, NeonAmber)) else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                        .clickable { onSelect(index) }.padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = if (active) Color(0xFF1B0E02) else TextPrimary.copy(alpha = 0.82f), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    if (index == 0 && unreadCount > 0) {
                        Box(
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 6.dp).clip(CircleShape).background(Danger).padding(horizontal = 6.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(unreadCount.coerceAtMost(99).toString(), color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}

@Composable
fun StatusPill(text: String, color: Color) {
    Box(
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(color.copy(alpha = 0.16f)).border(1.dp, color.copy(alpha = 0.38f), RoundedCornerShape(999.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
    ) { Text(text, color = color, style = MaterialTheme.typography.labelSmall) }
}

@Composable
fun NeonButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = NeonOrange, contentColor = Color(0xFF1B0E02), disabledContainerColor = Color.White.copy(alpha = 0.12f), disabledContentColor = TextMuted),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun GlassButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.09f), contentColor = TextPrimary),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun GlassTextField(value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, password: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        textStyle = TextStyle(color = TextPrimary, fontFamily = FontFamily.SansSerif, fontSize = 15.sp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = NeonOrange,
            unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
            focusedContainerColor = Color.White.copy(alpha = 0.075f),
            unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
            cursorColor = NeonOrange,
            focusedLabelColor = NeonAmber,
            unfocusedLabelColor = TextMuted,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
        ),
    )
}

@Composable
fun LockScreen(hasVault: Boolean, onSetup: (String) -> Unit, onUnlock: (String) -> Unit) {
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val context = LocalContext.current
    Box(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(22.dp), contentAlignment = Alignment.Center) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(NeonOrange, NeonAmber))),
                    contentAlignment = Alignment.Center,
                ) { Text("M", color = Color(0xFF1B0E02), fontWeight = FontWeight.ExtraBold, fontSize = 34.sp) }
                Text("Muse Account Manager", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
                Text(
                    if (hasVault) "Masukkan passphrase aplikasi untuk membuka vault lokal." else "Buat passphrase aplikasi. Ini bukan password Muse dan tidak dikirim ke mana pun.",
                    color = TextMuted,
                    style = MaterialTheme.typography.bodyLarge,
                )
                GlassTextField(pass, { pass = it }, "Passphrase aplikasi", password = true)
                if (!hasVault) GlassTextField(confirm, { confirm = it }, "Ulangi passphrase", password = true)
                NeonButton(if (hasVault) "Buka Control Center" else "Buat Vault Lokal", modifier = Modifier.fillMaxWidth()) {
                    if (pass.length < 8) Toast.makeText(context, "Minimal 8 karakter", Toast.LENGTH_SHORT).show()
                    else if (!hasVault && pass != confirm) Toast.makeText(context, "Passphrase tidak sama", Toast.LENGTH_SHORT).show()
                    else if (hasVault) onUnlock(pass) else onSetup(pass)
                }
                Text("Faza X TCP • by Astr", color = TextMuted.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
fun Dashboard(accounts: List<Account>, groups: List<AccountGroup>, logs: List<LogEntry>, onAddAccount: () -> Unit, onOpen: (Account) -> Unit, onReload: (Account) -> Unit, onToggleMute: (Account) -> Unit) {
    val active = accounts.firstOrNull { it.isActive }
    val sortedAccounts = accounts.sortedWith(
        compareByDescending<Account> { it.isActive }
            .thenByDescending { it.unreadCount }
            .thenByDescending { it.lastOpened ?: it.lastActive ?: 0L }
            .thenBy { it.label.lowercase() },
    )
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    StatusPill("DASHBOARD AKUN", NeonOrange)
                    Text(active?.label ?: "Belum ada akun aktif", style = MaterialTheme.typography.headlineLarge, color = TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Status login adalah terakhir diketahui dari aplikasi ini. Balasan dan belum dibaca dihitung lokal saat WebView akun masih hidup dan deteksi selesai menjawab berhasil.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatGlass("Akun", accounts.size.toString(), Modifier.weight(1f))
                        StatGlass("Login", accounts.count { it.sessionStatus == "confirmed_by_user" }.toString(), Modifier.weight(1f))
                        StatGlass("Balasan", accounts.sumOf { it.repliesToday }.toString(), Modifier.weight(1f))
                        StatGlass("Unread", accounts.sumOf { it.unreadCount }.toString(), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatGlass("Grup", groups.size.toString(), Modifier.weight(1f))
                        StatGlass("Profil", if (multiProfileSupported()) "ON" else "OFF", Modifier.weight(1f))
                    }
                }
            }
        }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(if (multiProfileSupported()) Success else Danger))
                    Column {
                        Text(if (multiProfileSupported()) "WebView multi-profile didukung" else "WebView multi-profile tidak didukung", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                        Text(if (multiProfileSupported()) "Setiap akun memakai profil WebView sendiri." else "Tombol Buka Muse menolak sesi bersama agar akun tidak tercampur.", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        item { SectionTitle("Semua akun") }
        if (accounts.isEmpty()) item { EmptyGlass("Belum ada akun", "Tambahkan akun dari menu Tambah, lalu login di jendela Muse resmi.", "Tambah akun", onAddAccount) }
        items(sortedAccounts) { account -> DashboardAccountCard(account, onOpen, onReload, onToggleMute) }
        item { SectionTitle("Aktivitas terakhir") }
        if (logs.isEmpty()) item { EmptyGlass("Belum ada aktivitas", "Log lokal akan muncul setelah akun ditambah atau sesi dibuka.") }
        items(logs.take(8)) { log -> LogGlass(log) }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
fun StatGlass(label: String, value: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.07f)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp)).padding(12.dp)) {
        Column {
            Text(value, color = NeonAmber, style = MaterialTheme.typography.titleLarge)
            Text(label, color = TextMuted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, color = TextPrimary, style = MaterialTheme.typography.titleLarge)
}

@Composable
fun EmptyGlass(title: String, body: String, actionText: String? = null, onAction: (() -> Unit)? = null) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = TextPrimary, style = MaterialTheme.typography.titleMedium)
            Text(body, color = TextMuted, style = MaterialTheme.typography.bodyMedium)
            if (actionText != null && onAction != null) NeonButton(actionText, modifier = Modifier.fillMaxWidth()) { onAction() }
        }
    }
}

@Composable
fun LogGlass(log: LogEntry) {
    Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.055f)).border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp)).padding(12.dp)) {
        Text("${formatTime(log.created)} • ${log.message}", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun DashboardAccountCard(account: Account, onOpen: (Account) -> Unit, onReload: (Account) -> Unit, onToggleMute: (Account) -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AccountCard(account)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatGlass("Balasan", account.repliesToday.toString(), Modifier.weight(1f))
                StatGlass("Unread", account.unreadCount.toString(), Modifier.weight(1f))
                StatGlass("Notif", if (account.muted) "BISU" else "ON", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeonButton("Buka", modifier = Modifier.weight(1f)) { onOpen(account) }
                GlassButton("Muat ulang", modifier = Modifier.weight(1f)) { onReload(account) }
                GlassButton(if (account.muted) "Aktifkan" else "Bisukan", modifier = Modifier.weight(1f)) { onToggleMute(account) }
            }
        }
    }
}

@Composable
fun AccountList(accounts: List<Account>, onAddAccount: () -> Unit, onOpen: (Account) -> Unit, onReload: (Account) -> Unit, onToggleMute: (Account) -> Unit, onConfirm: (Account) -> Unit, onActive: (Account) -> Unit, onRemoveSession: (Account) -> Unit, onDelete: (Account) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Spacer(Modifier.height(4.dp)) }
        item { SectionTitle("Semua akun") }
        if (accounts.isEmpty()) item { EmptyGlass("Belum ada akun", "Buat profil lokal pertama dari menu Tambah.", "Tambah akun", onAddAccount) }
        items(accounts) { account ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    AccountCard(account)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NeonButton("Buka Muse", modifier = Modifier.weight(1f)) { onOpen(account) }
                        GlassButton("Muat ulang", modifier = Modifier.weight(1f)) { onReload(account) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton("Sudah login", modifier = Modifier.weight(1f)) { onConfirm(account) }
                        GlassButton(if (account.muted) "Aktifkan notif" else "Bisukan", modifier = Modifier.weight(1f)) { onToggleMute(account) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { onActive(account) }) { Text("Aktifkan", color = NeonAmber) }
                        TextButton(onClick = { onRemoveSession(account) }) { Text("Hapus sesi", color = TextMuted) }
                        TextButton(onClick = { onDelete(account) }) { Text("Hapus", color = Danger) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
fun AccountSummaryCard(account: Account) {
    GlassCard(modifier = Modifier.fillMaxWidth()) { AccountCard(account) }
}

@Composable
fun AccountCard(account: Account) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            modifier = Modifier.size(56.dp).clip(CircleShape).background(Brush.linearGradient(listOf(NeonOrange, NeonAmber))),
            contentAlignment = Alignment.Center,
        ) { Text(account.label.firstOrNull()?.uppercase() ?: "M", color = Color(0xFF1B0E02), fontWeight = FontWeight.ExtraBold, fontSize = 24.sp) }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(account.label, color = TextPrimary, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (account.isActive) StatusPill("AKTIF", NeonOrange)
                if (account.unreadCount > 0) StatusPill("${account.unreadCount} BARU", Success)
                if (account.muted) StatusPill("BISU", Danger)
            }
            Text(account.detectedName?.let { "$it • ${account.displayName} • ${account.emailMasked}" } ?: "${account.displayName} • ${account.emailMasked}", color = TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Grup ${account.groupName ?: "-"} • ${sessionLabel(account.sessionStatus)}", color = TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Balasan hari ini ${account.repliesToday} • Belum dibaca ${account.unreadCount}", color = TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Terakhir dibuka ${account.lastOpened?.let { formatTime(it) } ?: account.lastActive?.let { formatTime(it) } ?: "-"}", color = TextMuted.copy(alpha = 0.78f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

fun sessionLabel(status: String): String = when (status) {
    "confirmed_by_user" -> "Sudah login"
    "login_window_opened" -> "Jendela login dibuka"
    "session_removed" -> "Sesi dihapus"
    "session_remove_pending_restart" -> "Hapus sesi pending restart"
    else -> "Belum login"
}

@Composable
fun AddAccountForm(onSave: (String, String, String, String, String) -> Unit) {
    var label by remember { mutableStateOf("") }
    var display by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusPill("PROFIL LOKAL", NeonOrange)
                    Text("Tambah akun Muse", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
                    Text("Isi metadata lokal saja. Login Muse dilakukan setelah akun dibuat, di jendela muse.ai resmi.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    GlassTextField(label, { label = it }, "Label akun")
                    GlassTextField(display, { display = it }, "Nama tampilan")
                    GlassTextField(email, { email = it }, "Email opsional")
                    GlassTextField(group, { group = it }, "Grup opsional")
                    GlassTextField(notes, { notes = it }, "Catatan opsional")
                    NeonButton("Simpan akun", modifier = Modifier.fillMaxWidth(), enabled = label.isNotBlank()) { onSave(label, display, email, group, notes) }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
fun ChipRow(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val active = option == selected
            Box(
                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                    .background(if (active) Brush.linearGradient(listOf(NeonOrange, NeonAmber)) else Brush.linearGradient(listOf(Color.White.copy(alpha = 0.07f), Color.White.copy(alpha = 0.07f))))
                    .border(1.dp, if (active) NeonOrange else Color.White.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                    .clickable { onSelect(option) }.padding(horizontal = 14.dp, vertical = 9.dp),
            ) { Text(option, color = if (active) Color(0xFF1B0E02) else TextPrimary.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@Composable
fun ChatScreen(db: AccountDb, chats: List<ChatEntry>, bridgeRequests: List<BridgeRequest>, onChanged: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var label by remember { mutableStateOf("") }
    var chatId by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("side") }
    var allowSend by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf("create") }
    var chatRef by remember { mutableStateOf("") }
    var payload by remember { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Spacer(Modifier.height(4.dp)) }
        item { SectionTitle("Chat Directory") }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusPill("ALLOWLIST CHAT", NeonOrange)
                    Text("Chat hanya bisa ditargetkan tooling bila masuk directory ini, sama seperti pola muse-mcp. Chat ID diambil dari Muse kamu sendiri.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    GlassTextField(label, { label = it }, "Label chat")
                    GlassTextField(chatId, { chatId = it }, "Chat ID")
                    ChipRow(listOf("main", "side", "bridge"), kind) { kind = it }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Izinkan kirim (Link)", color = TextPrimary, style = MaterialTheme.typography.bodyLarge)
                        Switch(checked = allowSend, onCheckedChange = { allowSend = it }, colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF1B0E02), checkedTrackColor = NeonOrange))
                    }
                    NeonButton("Tambah ke directory", modifier = Modifier.fillMaxWidth(), enabled = label.isNotBlank() && chatId.trim().length >= 8) {
                        val id = db.addChat(label, chatId, kind, allowSend)
                        if (id > 0) { label = ""; chatId = ""; Toast.makeText(context, "Chat ditambahkan", Toast.LENGTH_SHORT).show(); onChanged() }
                        else Toast.makeText(context, "Chat ID sudah terdaftar", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        if (chats.isEmpty()) item { EmptyGlass("Directory kosong", "Tambahkan chat ID Muse kamu agar tooling MCP punya target yang sah.") }
        items(chats.size) { index ->
            val chat = chats[index]
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(chat.label, color = TextPrimary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        StatusPill(chat.kind.uppercase(), if (chat.allowSend) Success else NeonOrange)
                    }
                    Text(chat.chatId, color = TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton("Salin ID", modifier = Modifier.weight(1f)) { clipboard.setText(AnnotatedString(chat.chatId)); Toast.makeText(context, "Chat ID disalin", Toast.LENGTH_SHORT).show() }
                        GlassButton("Hapus", modifier = Modifier.weight(1f)) { db.deleteChat(chat.id); onChanged() }
                    }
                }
            }
        }
        item { SectionTitle("Bridge Queue") }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusPill("LIFECYCLE REQUEST", NeonAmber)
                    Text("Request create/rename/archive/delete/read masuk antrean JSON dengan correlation ID. Eksekusinya butuh bridge chat atau pairing Link SDK; aplikasi tidak berpura-pura sudah menjalankannya.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    ChipRow(listOf("create", "rename", "archive", "read"), action) { action = it }
                    GlassTextField(chatRef, { chatRef = it }, "Target chat (label / ID)")
                    GlassTextField(payload, { payload = it }, "Payload (judul baru / catatan)")
                    NeonButton("Antrekan request", modifier = Modifier.fillMaxWidth(), enabled = chatRef.isNotBlank()) {
                        db.addBridgeRequest(action, chatRef, payload); chatRef = ""; payload = ""; Toast.makeText(context, "Request queued", Toast.LENGTH_SHORT).show(); onChanged()
                    }
                }
            }
        }
        items(bridgeRequests.size) { index ->
            val request = bridgeRequests[index]
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${request.action} -> ${request.chatRef}", color = TextPrimary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        StatusPill(request.status.uppercase(), NeonAmber)
                    }
                    Text("Correlation: ${request.correlationId}", color = TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (request.payload.isNotBlank()) Text(request.payload, color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton("Salin JSON", modifier = Modifier.weight(1f)) {
                            val json = JSONObject().apply { put("correlation_id", request.correlationId); put("action", request.action); put("chat", request.chatRef); put("payload", request.payload); put("status", request.status) }.toString(2)
                            clipboard.setText(AnnotatedString(json)); Toast.makeText(context, "JSON disalin", Toast.LENGTH_SHORT).show()
                        }
                        GlassButton("Hapus", modifier = Modifier.weight(1f)) { db.deleteBridgeRequest(request.id); onChanged() }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
fun McpScreen(db: AccountDb, accounts: List<Account>, chats: List<ChatEntry>, bridgeRequests: List<BridgeRequest>, jobs: List<JobEntry>, apiKeys: List<ApiKeyEntry>, connectedApps: List<ConnectedApp>, logs: List<LogEntry>, onOpenAccount: (Account) -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var importText by remember { mutableStateOf("") }
    var jobKind by remember { mutableStateOf("chat") }
    var jobPrompt by remember { mutableStateOf("") }
    var keyName by remember { mutableStateOf("") }
    var keyScope by remember { mutableStateOf("read") }
    var newKey by remember { mutableStateOf<String?>(null) }
    var approvalCode by remember { mutableStateOf("") }
    var appName by remember { mutableStateOf("") }
    var enteredCode by remember { mutableStateOf("") }
    val localTools = listOf("directory_list", "directory_set", "bridge_queue_create", "bridge_request_get", "registry_export", "registry_import", "job_create", "job_list", "job_cancel", "api_key_create", "audit_log")
    val linkTools = listOf("chat_send", "chat_ask", "chat_history", "chat_events", "voice_target")
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Spacer(Modifier.height(4.dp)) }
        item { SectionTitle("MCP Control Center") }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusPill("MODEL CONTEXT PROTOCOL", NeonOrange)
                    Text("Tool lokal siap dipakai sekarang. Tool Link (kirim/tanya chat) aktif setelah host dipairing dengan Muse gadget Link SDK dan SDK token dari gadgets.muse.ai.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill("${chats.size} CHAT", Success)
                        StatusPill("${bridgeRequests.count { it.status == "queued" }} QUEUED", NeonAmber)
                        StatusPill("${logs.size} AUDIT", NeonOrange)
                    }
                    NeonButton("Salin config MCP", modifier = Modifier.fillMaxWidth()) {
                        val config = JSONObject().apply {
                            put("mcpServers", JSONObject().apply {
                                put("muse-account-manager", JSONObject().apply {
                                    put("command", "muse-account-mcp")
                                    put("args", JSONArray().put("--stdio"))
                                    put("env", JSONObject().apply { put("MUSE_MCP_DIRECTORY", "directory.json") })
                                })
                            })
                        }.toString(2)
                        clipboard.setText(AnnotatedString(config)); Toast.makeText(context, "Config MCP disalin", Toast.LENGTH_SHORT).show()
                    }
                    GlassButton("Salin registry JSON", modifier = Modifier.fillMaxWidth()) { clipboard.setText(AnnotatedString(db.exportDirectoryJson())); Toast.makeText(context, "Registry disalin", Toast.LENGTH_SHORT).show() }
                }
            }
        }
        item { SectionTitle("Studio Jobs") }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusPill("JOB QUEUE", NeonOrange)
                    Text("Job menyiapkan prompt untuk akun aktif. Eksekusi tetap kamu lakukan sendiri di Muse resmi; aplikasi tidak mengotomasi sesi Muse.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    ChipRow(listOf("chat", "image", "video"), jobKind) { jobKind = it }
                    GlassTextField(jobPrompt, { jobPrompt = it }, "Prompt job")
                    NeonButton("Antrekan job", modifier = Modifier.fillMaxWidth(), enabled = jobPrompt.isNotBlank()) {
                        val accountLabel = accounts.firstOrNull { it.isActive }?.label ?: accounts.firstOrNull()?.label ?: "tanpa akun"
                        db.addJob(jobKind, jobPrompt, accountLabel); jobPrompt = ""; Toast.makeText(context, "Job queued", Toast.LENGTH_SHORT).show(); onChanged()
                    }
                }
            }
        }
        items(jobs.size) { index ->
            val job = jobs[index]
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${job.kind} • ${job.accountLabel}", color = TextPrimary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        StatusPill(job.status.uppercase(), if (job.status == "done") Success else NeonAmber)
                    }
                    Text(job.prompt, color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton("Jalankan", modifier = Modifier.weight(1f)) {
                            clipboard.setText(AnnotatedString(job.prompt))
                            val account = accounts.firstOrNull { it.label == job.accountLabel } ?: accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()
                            if (account != null) { db.setJobStatus(job.id, "running"); onOpenAccount(account); onChanged() } else Toast.makeText(context, "Buat akun dulu", Toast.LENGTH_LONG).show()
                        }
                        GlassButton("Selesai", modifier = Modifier.weight(1f)) { db.setJobStatus(job.id, "done"); onChanged() }
                        GlassButton("Batal", modifier = Modifier.weight(1f)) { db.setJobStatus(job.id, "cancelled"); onChanged() }
                    }
                }
            }
        }
        item { SectionTitle("Agent Connect") }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusPill("API KEY + APPROVAL", NeonAmber)
                    Text("API key lokal untuk tooling MCP kamu: tersimpan sebagai hash, bisa dicabut kapan saja. Approval agent memakai kode 6 digit yang tampil di layar ini.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    GlassTextField(keyName, { keyName = it }, "Nama API key")
                    ChipRow(listOf("read", "write"), keyScope) { keyScope = it }
                    NeonButton("Buat API key", modifier = Modifier.fillMaxWidth(), enabled = keyName.isNotBlank()) {
                        newKey = db.createApiKey(keyName, keyScope); keyName = ""; onChanged()
                    }
                    newKey?.let { key ->
                        Text("Key baru (salin sekarang, tidak ditampilkan lagi):", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                        Text(key, color = NeonAmber, style = MaterialTheme.typography.bodyMedium)
                        GlassButton("Salin key", modifier = Modifier.fillMaxWidth()) { clipboard.setText(AnnotatedString(key)); Toast.makeText(context, "Key disalin", Toast.LENGTH_SHORT).show() }
                    }
                    GlassButton("Buat kode approval", modifier = Modifier.fillMaxWidth()) { approvalCode = (100000..999999).random().toString() }
                    if (approvalCode.isNotEmpty()) Text("Kode approval: $approvalCode", color = NeonAmber, style = MaterialTheme.typography.titleMedium)
                    GlassTextField(appName, { appName = it }, "Nama agent/app")
                    GlassTextField(enteredCode, { enteredCode = it }, "Masukkan kode 6 digit")
                    NeonButton("Setujui agent", modifier = Modifier.fillMaxWidth(), enabled = appName.isNotBlank() && approvalCode.isNotEmpty() && enteredCode == approvalCode) {
                        db.approveApp(appName); appName = ""; enteredCode = ""; approvalCode = ""; Toast.makeText(context, "Agent disetujui", Toast.LENGTH_SHORT).show(); onChanged()
                    }
                }
            }
        }
        items(apiKeys.size) { index ->
            val key = apiKeys[index]
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(key.name, color = TextPrimary, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("scope ${key.scope} • ${if (key.revoked) "dicabut" else "aktif"}", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!key.revoked) GlassButton("Cabut") { db.revokeApiKey(key.id); onChanged() }
                }
            }
        }
        items(connectedApps.size) { index ->
            val app = connectedApps[index]
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.name, color = TextPrimary, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (app.revoked) "dicabut" else "terhubung", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!app.revoked) GlassButton("Cabut") { db.revokeApp(app.id); onChanged() }
                }
            }
        }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Tool lokal", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                    localTools.forEach { tool -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(tool, color = TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)); StatusPill("READY", Success) } }
                    Text("Tool Link SDK", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                    linkTools.forEach { tool -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text(tool, color = TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)); StatusPill("PAIRING", NeonAmber) } }
                }
            }
        }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Import registry", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                    GlassTextField(importText, { importText = it }, "Tempel registry JSON")
                    NeonButton("Import chat", modifier = Modifier.fillMaxWidth(), enabled = importText.isNotBlank()) {
                        runCatching { db.importDirectoryJson(importText) }
                            .onSuccess { Toast.makeText(context, "$it chat terimport", Toast.LENGTH_SHORT).show(); importText = ""; onChanged() }
                            .onFailure { Toast.makeText(context, "JSON tidak valid", Toast.LENGTH_LONG).show() }
                    }
                }
            }
        }
        item { SectionTitle("Audit log") }
        if (logs.isEmpty()) item { EmptyGlass("Belum ada audit", "Aktivitas directory, bridge, dan akun akan tercatat di sini.") }
        items(logs.size) { index ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(logs[index].message, color = TextPrimary, style = MaterialTheme.typography.bodyMedium)
                    Text(formatTime(logs[index].created), color = TextMuted.copy(alpha = 0.78f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
fun GatewayScreen(db: AccountDb, accounts: List<Account>, passphrase: String, onChanged: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val activeAccount = accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()
    var selectedAccountId by remember(accounts) { mutableStateOf(activeAccount?.id) }
    val selectedAccount = accounts.firstOrNull { it.id == selectedAccountId } ?: activeAccount
    var baseUrl by remember { mutableStateOf(db.gatewayBaseUrl()) }
    var model by remember(selectedAccount?.id) { mutableStateOf(db.gatewayModelFor(selectedAccount?.id)) }
    var apiKey by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("Halo, balas satu kalimat singkat.") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Belum dites") }
    var output by remember { mutableStateOf("") }
    var modelsText by remember { mutableStateOf("") }

    fun runGateway(label: String, block: () -> String) {
        if (busy) return
        busy = true
        status = "$label berjalan..."
        Thread {
            val result = runCatching(block)
            Handler(Looper.getMainLooper()).post {
                busy = false
                result.onSuccess { text ->
                    status = "$label berhasil"
                    output = text
                    db.log(selectedAccount?.id, "Faza Gateway $label berhasil")
                }.onFailure { err ->
                    status = "$label gagal"
                    output = err.message ?: "Request gagal"
                    db.log(selectedAccount?.id, "Faza Gateway $label gagal")
                }
                onChanged()
            }
        }.start()
    }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Spacer(Modifier.height(4.dp)) }
        item { SectionTitle("Faza Gateway") }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusPill("OPENAI-COMPATIBLE LINK", NeonOrange)
                    Text("Hubungkan Muse Account Manager ke Faza Gateway. Gateway memakai provider API resmi; sesi Muse tetap terpisah di WebView resmi dan tidak dijadikan API.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(selectedAccount?.label ?: "TANPA AKUN", Success)
                        StatusPill(if (db.hasGatewayApiKey()) "KEY TERSIMPAN" else "KEY BELUM ADA", if (db.hasGatewayApiKey()) Success else NeonAmber)
                        StatusPill(if (busy) "BUSY" else "SIAP", if (busy) NeonAmber else Success)
                    }
                    if (accounts.isNotEmpty()) {
                        Text("Profil Muse untuk mapping model", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                        ChipRow(accounts.map { it.label }, selectedAccount?.label ?: "") { label ->
                            selectedAccountId = accounts.firstOrNull { it.label == label }?.id
                        }
                    } else {
                        Text("Buat akun Muse dulu bila ingin mapping model per profil. Tes gateway tetap bisa memakai model default.", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                    GlassTextField(baseUrl, { baseUrl = it }, "Base URL gateway")
                    GlassTextField(model, { model = it }, "Model gateway")
                    GlassTextField(apiKey, { apiKey = it }, if (db.hasGatewayApiKey()) "API key baru (kosongkan bila tetap)" else "API key gateway", password = true)
                    NeonButton("Simpan koneksi", modifier = Modifier.fillMaxWidth(), enabled = baseUrl.isNotBlank() && model.isNotBlank()) {
                        db.saveGatewayConfig(baseUrl, selectedAccount?.id, model, apiKey, passphrase)
                        apiKey = ""
                        Toast.makeText(context, "Koneksi gateway disimpan", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton("Hapus key", modifier = Modifier.weight(1f)) { db.clearGatewayApiKey(); Toast.makeText(context, "Key gateway dihapus", Toast.LENGTH_SHORT).show(); onChanged() }
                        GlassButton("Salin base URL", modifier = Modifier.weight(1f)) { clipboard.setText(AnnotatedString(baseUrl)); Toast.makeText(context, "Base URL disalin", Toast.LENGTH_SHORT).show() }
                    }
                    Text("HTTP hanya diizinkan untuk localhost/127.0.0.1. Untuk LAN/VPS pakai HTTPS atau tunnel aman.", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Tes koneksi", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                    Text(status, color = NeonAmber, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton("Health", modifier = Modifier.weight(1f)) {
                            runGateway("Health") { gatewayHealth(baseUrl) }
                        }
                        GlassButton("Models", modifier = Modifier.weight(1f)) {
                            runGateway("Models") {
                                val text = gatewayModels(baseUrl, db.gatewayApiKey(passphrase))
                                modelsText = text
                                text
                            }
                        }
                    }
                    GlassTextField(prompt, { prompt = it }, "Prompt tes chat")
                    NeonButton("Tes chat", modifier = Modifier.fillMaxWidth(), enabled = !busy && prompt.isNotBlank()) {
                        runGateway("Chat") {
                            gatewayChat(baseUrl, db.gatewayApiKey(passphrase), model, selectedAccount?.label ?: "Muse Account Manager", prompt)
                        }
                    }
                    GlassButton("Tes tool call", modifier = Modifier.fillMaxWidth()) {
                        runGateway("Tool call") {
                            gatewayToolCallTest(baseUrl, db.gatewayApiKey(passphrase), model, selectedAccount?.label ?: "Muse Account Manager")
                        }
                    }
                }
            }
        }
        if (modelsText.isNotBlank()) item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Model tersedia", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                    Text(modelsText, color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (output.isNotBlank()) item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Output terakhir", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                    Text(output, color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                    GlassButton("Salin output", modifier = Modifier.fillMaxWidth()) { clipboard.setText(AnnotatedString(output)); Toast.makeText(context, "Output disalin", Toast.LENGTH_SHORT).show() }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

private fun gatewayRoot(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    return if (clean.endsWith("/v1")) clean.removeSuffix("/v1") else clean
}

private fun gatewayApiBase(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    return if (clean.endsWith("/v1")) clean else "$clean/v1"
}

private fun gatewayHealth(baseUrl: String): String {
    val body = httpRequest("GET", gatewayRoot(baseUrl) + "/health", null, null)
    val json = JSONObject(body)
    return "status=${json.optString("status", "unknown")} providers=${json.optInt("providers", 0)} models=${json.optInt("models", 0)}"
}

private fun gatewayModels(baseUrl: String, apiKey: String?): String {
    val body = httpRequest("GET", gatewayApiBase(baseUrl) + "/models", apiKey, null)
    val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
    if (data.length() == 0) return "Tidak ada model terdaftar"
    return buildList {
        for (i in 0 until data.length()) {
            val item = data.getJSONObject(i)
            add("${item.optString("id")} (${item.optString("tool_mode", "native")})")
        }
    }.joinToString("\n")
}

private fun gatewayChat(baseUrl: String, apiKey: String?, model: String, profileLabel: String, prompt: String): String {
    val payload = JSONObject().apply {
        put("model", model)
        put("messages", JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", "You are connected through Faza Gateway from Muse Account Manager profile $profileLabel. Answer briefly.")
            })
            put(JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            })
        })
    }
    val body = httpRequest("POST", gatewayApiBase(baseUrl) + "/chat/completions", apiKey, payload.toString())
    return extractChatOutput(body)
}

private fun gatewayToolCallTest(baseUrl: String, apiKey: String?, model: String, profileLabel: String): String {
    val payload = JSONObject().apply {
        put("model", model)
        put("messages", JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", "You are connected through Faza Gateway from Muse Account Manager profile $profileLabel.")
            })
            put(JSONObject().apply {
                put("role", "user")
                put("content", "Gunakan tool read_file untuk membaca README.md")
            })
        })
        put("tools", JSONArray().apply {
            put(JSONObject().apply {
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", "read_file")
                    put("description", "Read a local file by path")
                    put("parameters", JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject().apply {
                            put("path", JSONObject().apply { put("type", "string") })
                        })
                        put("required", JSONArray().put("path"))
                    })
                })
            })
        })
    }
    val body = httpRequest("POST", gatewayApiBase(baseUrl) + "/chat/completions", apiKey, payload.toString())
    return extractChatOutput(body)
}

private fun extractChatOutput(body: String): String {
    val root = JSONObject(body)
    val choice = root.optJSONArray("choices")?.optJSONObject(0) ?: return body.take(1200)
    val message = choice.optJSONObject("message") ?: return body.take(1200)
    val calls = message.optJSONArray("tool_calls")
    if (calls != null && calls.length() > 0) {
        return buildList {
            add("finish_reason=${choice.optString("finish_reason", "tool_calls")}")
            for (i in 0 until calls.length()) {
                val fn = calls.getJSONObject(i).optJSONObject("function")
                add("tool=${fn?.optString("name")} arguments=${fn?.optString("arguments")}")
            }
        }.joinToString("\n")
    }
    val content = message.optString("content", "")
    return content.ifBlank { body.take(1200) }
}

private fun httpRequest(method: String, urlText: String, apiKey: String?, body: String?): String {
    val connection = (URL(urlText).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 15000
        readTimeout = 60000
        setRequestProperty("Accept", "application/json")
        if (!apiKey.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
        if (body != null) {
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
    }
    if (body != null) {
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
    }
    val code = connection.responseCode
    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
    val text = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() } } ?: ""
    connection.disconnect()
    if (code !in 200..299) error("HTTP $code: ${text.take(500)}")
    return text
}

@Composable
fun GroupsScreen(groups: List<AccountGroup>, onAdd: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Grup akun", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
                    Text("Kelompokkan profil lokal, misalnya pribadi, kerja, atau testing.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassTextField(name, { name = it }, "Nama grup", modifier = Modifier.weight(1f))
                        NeonButton("Tambah", enabled = name.isNotBlank()) { onAdd(name); name = "" }
                    }
                }
            }
        }
        if (groups.isEmpty()) item { EmptyGlass("Belum ada grup", "Grup akan muncul di sini setelah dibuat.") }
        items(groups) { group ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(NeonOrange))
                    Text(group.name, color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
fun SecurityScreen(accounts: List<Account>, logs: List<LogEntry>, onLock: () -> Unit) {
    val context = LocalContext.current
    val versionName = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrDefault("tidak diketahui") }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusPill("SECURITY CENTER", NeonOrange)
                    Text("Keamanan lokal", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
                    Text("Email lengkap dan catatan dienkripsi lokal dengan passphrase aplikasi. Password Muse tidak disimpan. Cookie sesi dikelola WebView per profil dan tidak diimpor aplikasi.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    Text(if (multiProfileSupported()) "Multi-profile WebView didukung di perangkat ini." else "Multi-profile tidak didukung; Buka Muse menolak sesi bersama agar akun tidak tercampur.", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                    NeonButton("Kunci aplikasi", modifier = Modifier.fillMaxWidth()) { onLock() }
                }
            }
        }
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusPill("UPDATE", NeonOrange)
                    Text("Versi $versionName", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                    Text("APK release ditandatangani kunci Faza X TCP yang sama, jadi update tinggal timpa dan sesi WebView tidak dihapus oleh installer. Repo masih privat, jadi cek update otomatis dari GitHub tidak diaktifkan.", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                    GlassButton("Buka GitHub repo", modifier = Modifier.fillMaxWidth()) {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/fazaroot/muse-account-manager/releases")))
                    }
                }
            }
        }
        item { SectionTitle("Status akun") }
        if (accounts.isEmpty()) item { EmptyGlass("Belum ada akun", "Status sesi akun akan muncul di sini.") }
        items(accounts) { account ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(account.label, color = TextPrimary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    StatusPill(sessionLabel(account.sessionStatus), if (account.sessionStatus == "confirmed_by_user") Success else NeonOrange)
                }
            }
        }
        item { SectionTitle("Log aktivitas") }
        items(logs) { log -> LogGlass(log) }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

fun openClaude(context: Context, db: AccountDb, account: Account, reload: Boolean = false, after: () -> Unit) {
    if (!multiProfileSupported()) {
        Toast.makeText(context, "WebView perangkat ini tidak mendukung multi-profile; sesi tidak dibuka agar akun tidak tercampur", Toast.LENGTH_LONG).show()
        return
    }
    db.setActive(account.id)
    db.markOpened(account.id)
    db.setSession(account.id, "login_window_opened")
    val intent = Intent(context, MuseWebViewActivity::class.java).apply {
        putExtra(MuseWebViewActivity.EXTRA_PROFILE, account.profileName)
        putExtra(MuseWebViewActivity.EXTRA_LABEL, account.label)
        putExtra(MuseWebViewActivity.EXTRA_URL, MUSE_URL)
        putExtra(MuseWebViewActivity.EXTRA_RELOAD, reload)
    }
    context.startActivity(intent)
    after()
}

fun removeSession(context: Context, db: AccountDb, account: Account, quiet: Boolean = false) {
    if (!multiProfileSupported()) {
        if (!quiet) Toast.makeText(context, "Multi-profile tidak didukung; tidak ada profil terpisah untuk dihapus", Toast.LENGTH_LONG).show()
        db.setSession(account.id, "session_removed")
        return
    }
    val removed = runCatching { ProfileStore.getInstance().deleteProfile(account.profileName) }.getOrElse { false }
    db.setSession(account.id, if (removed) "session_removed" else "session_remove_pending_restart")
    if (!quiet) Toast.makeText(context, if (removed) "Sesi profil dihapus" else "Tutup jendela Muse/restart aplikasi lalu hapus sesi lagi", Toast.LENGTH_LONG).show()
}

fun formatTime(value: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(value))
