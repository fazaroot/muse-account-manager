package com.astr.museaccountmanager

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Bundle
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
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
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
)

data class AccountGroup(val id: String, val name: String)
data class LogEntry(val message: String, val created: Long)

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

class AccountDb(context: Context) : SQLiteOpenHelper(context, "muse-account-manager.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE accounts(id TEXT PRIMARY KEY,label TEXT NOT NULL UNIQUE COLLATE NOCASE,display_name TEXT NOT NULL,email_masked TEXT NOT NULL,email_cipher TEXT,group_id TEXT,notes_cipher TEXT,profile_name TEXT NOT NULL UNIQUE,session_status TEXT NOT NULL,last_active INTEGER,created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE account_groups(id TEXT PRIMARY KEY,name TEXT NOT NULL UNIQUE COLLATE NOCASE)")
        db.execSQL("CREATE TABLE activity_logs(id TEXT PRIMARY KEY,account_id TEXT,message TEXT NOT NULL,created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE settings(key TEXT PRIMARY KEY,value TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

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
        return readableDatabase.query("accounts", arrayOf("id", "label", "display_name", "email_masked", "group_id", "profile_name", "session_status", "last_active"), null, null, null, null, "label COLLATE NOCASE").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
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
                    AppHeader(accounts.firstOrNull { it.isActive })
                    Box(modifier = Modifier.weight(1f)) {
                        when (tab) {
                            0 -> Dashboard(accounts, groups, logs) { tab = 2 }
                            1 -> AccountList(
                                accounts = accounts,
                                onAddAccount = { tab = 2 },
                                onOpen = { account -> openClaude(context, db, account) { refresh++ } },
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
                            else -> SecurityScreen(accounts, logs) { passphrase = null }
                        }
                    }
                    Text("Faza X TCP • by Astr", color = TextMuted.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp))
                    BottomNav(tab) { tab = it }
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
fun AppHeader(active: Account?) {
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
        StatusPill("LOCAL", NeonOrange)
    }
}

@Composable
fun BottomNav(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf("Home", "Akun", "Tambah", "Grup", "Aman")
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
fun Dashboard(accounts: List<Account>, groups: List<AccountGroup>, logs: List<LogEntry>, onAddAccount: () -> Unit) {
    val active = accounts.firstOrNull { it.isActive }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    StatusPill("CONTROL CENTER", NeonOrange)
                    Text(active?.label ?: "Belum ada akun aktif", style = MaterialTheme.typography.headlineLarge, color = TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Kelola profil Muse lokal dengan sesi WebView terpisah per akun. Login tetap dilakukan sendiri di muse.ai resmi.", color = TextMuted, style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatGlass("Akun", accounts.size.toString(), Modifier.weight(1f))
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
        item { SectionTitle("Akun terbaru") }
        if (accounts.isEmpty()) item { EmptyGlass("Belum ada akun", "Tambahkan akun dari menu Tambah, lalu login di jendela Muse resmi.", "Tambah akun", onAddAccount) }
        items(accounts.take(5)) { account -> AccountSummaryCard(account) }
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
fun AccountList(accounts: List<Account>, onAddAccount: () -> Unit, onOpen: (Account) -> Unit, onConfirm: (Account) -> Unit, onActive: (Account) -> Unit, onRemoveSession: (Account) -> Unit, onDelete: (Account) -> Unit) {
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
                        GlassButton("Sudah login", modifier = Modifier.weight(1f)) { onConfirm(account) }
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
            }
            Text("${account.displayName} • ${account.emailMasked}", color = TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Grup ${account.groupName ?: "-"} • ${sessionLabel(account.sessionStatus)}", color = TextMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Terakhir aktif ${account.lastActive?.let { formatTime(it) } ?: "-"}", color = TextMuted.copy(alpha = 0.78f), style = MaterialTheme.typography.bodyMedium)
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

fun openClaude(context: Context, db: AccountDb, account: Account, after: () -> Unit) {
    if (!multiProfileSupported()) {
        Toast.makeText(context, "WebView perangkat ini tidak mendukung multi-profile; sesi tidak dibuka agar akun tidak tercampur", Toast.LENGTH_LONG).show()
        return
    }
    db.setActive(account.id)
    db.setSession(account.id, "login_window_opened")
    val intent = Intent(context, MuseWebViewActivity::class.java).apply {
        putExtra(MuseWebViewActivity.EXTRA_PROFILE, account.profileName)
        putExtra(MuseWebViewActivity.EXTRA_LABEL, account.label)
        putExtra(MuseWebViewActivity.EXTRA_URL, MUSE_URL)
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
