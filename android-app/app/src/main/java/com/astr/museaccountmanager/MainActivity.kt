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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(db: AccountDb) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    var passphrase by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val vaultSalt = remember(refresh) { db.setting("vault_salt") }
    val accounts = remember(refresh) { db.accounts() }
    val groups = remember(refresh) { db.groups() }
    val logs = remember(refresh) { db.logs() }

    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize()) {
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
                val tabs = listOf("Dashboard", "Akun", "Tambah", "Grup", "Keamanan")
                Scaffold(topBar = { TopAppBar(title = { Text("Muse Account Manager") }) }) { padding ->
                    Column(modifier = Modifier.padding(padding).fillMaxSize()) {
                        TabRow(selectedTabIndex = tab) {
                            tabs.forEachIndexed { index, title -> Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) }) }
                        }
                        when (tab) {
                            0 -> Dashboard(accounts, groups, logs)
                            1 -> AccountList(
                                accounts = accounts,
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
                }
            }
        }
    }
}

@Composable
fun LockScreen(hasVault: Boolean, onSetup: (String) -> Unit, onUnlock: (String) -> Unit) {
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Muse Account Manager", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(if (hasVault) "Masukkan passphrase aplikasi untuk membuka data lokal." else "Buat passphrase aplikasi. Passphrase ini bukan password Muse dan tidak dikirim ke mana pun.")
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(pass, { pass = it }, label = { Text("Passphrase aplikasi") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        if (!hasVault) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(confirm, { confirm = it }, label = { Text("Ulangi passphrase") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                if (pass.length < 8) Toast.makeText(context, "Minimal 8 karakter", Toast.LENGTH_SHORT).show()
                else if (!hasVault && pass != confirm) Toast.makeText(context, "Passphrase tidak sama", Toast.LENGTH_SHORT).show()
                else if (hasVault) onUnlock(pass) else onSetup(pass)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (hasVault) "Buka" else "Buat vault lokal") }
    }
}

@Composable
fun Dashboard(accounts: List<Account>, groups: List<AccountGroup>, logs: List<LogEntry>) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Ringkasan", fontWeight = FontWeight.Bold)
                    Text("${accounts.size} akun • ${groups.size} grup")
                    Text("WebView multi-profile: ${if (multiProfileSupported()) "didukung" else "tidak didukung di WebView perangkat ini"}")
                    Text("Login dilakukan sendiri di muse.ai resmi. Aplikasi tidak menyimpan password Muse dan tidak mengimpor cookie.")
                }
            }
        }
        if (accounts.isEmpty()) item { Text("Belum ada akun. Tambahkan akun dari tab Tambah.") }
        items(accounts) { account -> AccountCard(account) }
        item { Text("Log terakhir", fontWeight = FontWeight.Bold) }
        items(logs.take(8)) { log -> Text("${formatTime(log.created)} • ${log.message}") }
    }
}

@Composable
fun AccountList(accounts: List<Account>, onOpen: (Account) -> Unit, onConfirm: (Account) -> Unit, onActive: (Account) -> Unit, onRemoveSession: (Account) -> Unit, onDelete: (Account) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (accounts.isEmpty()) item { Text("Belum ada akun.") }
        items(accounts) { account ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccountCard(account)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onOpen(account) }) { Text("Buka Muse") }
                        OutlinedButton(onClick = { onConfirm(account) }) { Text("Sudah login") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onActive(account) }) { Text("Aktifkan") }
                        OutlinedButton(onClick = { onRemoveSession(account) }) { Text("Hapus sesi") }
                        OutlinedButton(onClick = { onDelete(account) }) { Text("Hapus") }
                    }
                }
            }
        }
    }
}

@Composable
fun AccountCard(account: Account) {
    Column {
        Text(account.label + if (account.isActive) " • aktif" else "", fontWeight = FontWeight.Bold)
        Text("${account.displayName} • ${account.emailMasked}")
        Text("Grup: ${account.groupName ?: "-"} • Sesi: ${account.sessionStatus}")
        Text("Terakhir aktif: ${account.lastActive?.let { formatTime(it) } ?: "-"}")
    }
}

@Composable
fun AddAccountForm(onSave: (String, String, String, String, String) -> Unit) {
    var label by remember { mutableStateOf("") }
    var display by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Tambah akun", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Isi metadata lokal saja. Login Muse dilakukan setelah akun dibuat, di jendela muse.ai resmi.")
        OutlinedTextField(label, { label = it }, label = { Text("Label akun") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(display, { display = it }, label = { Text("Nama tampilan") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(email, { email = it }, label = { Text("Email opsional") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(group, { group = it }, label = { Text("Grup opsional") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(notes, { notes = it }, label = { Text("Catatan opsional") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { onSave(label, display, email, group, notes) }, enabled = label.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Simpan akun") }
    }
}

@Composable
fun GroupsScreen(groups: List<AccountGroup>, onAdd: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Grup akun", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Nama grup") }, modifier = Modifier.weight(1f))
            Button(onClick = { onAdd(name); name = "" }, enabled = name.isNotBlank()) { Text("Tambah") }
        }
        if (groups.isEmpty()) Text("Belum ada grup.")
        groups.forEach { Text("• ${it.name}") }
    }
}

@Composable
fun SecurityScreen(accounts: List<Account>, logs: List<LogEntry>, onLock: () -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Keamanan", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Email lengkap dan catatan dienkripsi lokal dengan passphrase aplikasi. Password Muse tidak disimpan. Cookie sesi dikelola WebView per profil dan tidak diimpor aplikasi.")
            Text("Multi-profile WebView: ${if (multiProfileSupported()) "didukung" else "tidak didukung"}. Jika tidak didukung, tombol Buka Muse menolak membuka sesi bersama agar akun tidak tercampur.")
            Spacer(Modifier.height(8.dp))
            Button(onClick = onLock) { Text("Kunci aplikasi") }
        }
        item { Text("Akun", fontWeight = FontWeight.Bold) }
        items(accounts) { Text("${it.label}: ${it.sessionStatus}") }
        item { Text("Log", fontWeight = FontWeight.Bold) }
        items(logs) { Text("${formatTime(it.created)} • ${it.message}") }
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
