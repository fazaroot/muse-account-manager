use aes_gcm::{
    aead::{Aead, KeyInit},
    Aes256Gcm, Nonce,
};
use argon2::Argon2;
use base64::{engine::general_purpose::STANDARD as BASE64, Engine as _};
use rand::{rngs::OsRng, RngCore};
use rusqlite::{params, Connection, OptionalExtension, Row};
use serde::{Deserialize, Serialize};
use std::{
    path::Path,
    time::{SystemTime, UNIX_EPOCH},
};
use thiserror::Error;
use uuid::Uuid;

pub const MUSE_URL: &str = "https://muse.ai";
const VAULT_VERIFIER: &str = "muse-account-manager-vault-v1";
const SCHEMA_VERSION: i64 = 1;

#[derive(Debug, Error)]
pub enum CoreError {
    #[error("database error: {0}")]
    Database(#[from] rusqlite::Error),
    #[error("validation error: {0}")]
    Validation(String),
    #[error("not found: {0}")]
    NotFound(String),
    #[error("vault is locked")]
    VaultLocked,
    #[error("vault passphrase is not set")]
    VaultNotSetup,
    #[error("crypto error: {0}")]
    Crypto(String),
    #[error("json error: {0}")]
    Json(#[from] serde_json::Error),
}

pub type CoreResult<T> = Result<T, CoreError>;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum AuthStatus {
    Unknown,
    NeedsLogin,
    ConfirmedByUser,
    LoggedOut,
}

impl AuthStatus {
    fn as_str(&self) -> &'static str {
        match self {
            Self::Unknown => "unknown",
            Self::NeedsLogin => "needs_login",
            Self::ConfirmedByUser => "confirmed_by_user",
            Self::LoggedOut => "logged_out",
        }
    }
    fn from_str(value: &str) -> Self {
        match value {
            "needs_login" => Self::NeedsLogin,
            "confirmed_by_user" => Self::ConfirmedByUser,
            "logged_out" => Self::LoggedOut,
            _ => Self::Unknown,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum SessionStatus {
    Unknown,
    NeedsLogin,
    ActiveConfirmedByUser,
    Expired,
    Removed,
}

impl SessionStatus {
    fn as_str(&self) -> &'static str {
        match self {
            Self::Unknown => "unknown",
            Self::NeedsLogin => "needs_login",
            Self::ActiveConfirmedByUser => "active_confirmed_by_user",
            Self::Expired => "expired",
            Self::Removed => "removed",
        }
    }
    fn from_str(value: &str) -> Self {
        match value {
            "needs_login" => Self::NeedsLogin,
            "active_confirmed_by_user" => Self::ActiveConfirmedByUser,
            "expired" => Self::Expired,
            "removed" => Self::Removed,
            _ => Self::Unknown,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum IsolationMode {
    ProfileIdentifier,
    DataDirectory,
    UnsupportedShared,
}

pub fn isolation_mode_for_platform(os: &str) -> IsolationMode {
    match os {
        "windows" | "macos" | "ios" => IsolationMode::ProfileIdentifier,
        "linux" => IsolationMode::DataDirectory,
        _ => IsolationMode::UnsupportedShared,
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AccountGroup {
    pub id: String,
    pub name: String,
    pub color: String,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AccountSummary {
    pub id: String,
    pub label: String,
    pub display_name: String,
    pub email_masked: Option<String>,
    pub group_id: Option<String>,
    pub group_name: Option<String>,
    pub auth_status: AuthStatus,
    pub session_status: SessionStatus,
    pub last_login_at: Option<i64>,
    pub last_active_at: Option<i64>,
    pub created_at: i64,
    pub updated_at: i64,
    pub is_active: bool,
    pub profile_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AccountDetails {
    pub summary: AccountSummary,
    pub email: Option<String>,
    pub notes: Option<String>,
    pub sensitive_locked: bool,
    pub profile_dir_name: String,
    pub isolation_mode: IsolationMode,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ActivityLog {
    pub id: String,
    pub account_id: Option<String>,
    pub event_type: String,
    pub message: String,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppSettings {
    pub active_account_id: Option<String>,
    pub auto_lock_minutes: i64,
    pub session_timeout_minutes: i64,
    pub theme: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SecurityStatus {
    pub passphrase_set: bool,
    pub unlocked: bool,
    pub sensitive_fields_encrypted: bool,
    pub database_encryption: String,
    pub stores_muse_passwords: bool,
    pub imports_session_cookies: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Bootstrap {
    pub accounts: Vec<AccountSummary>,
    pub groups: Vec<AccountGroup>,
    pub settings: AppSettings,
    pub logs: Vec<ActivityLog>,
    pub security: SecurityStatus,
    pub platform_isolation_mode: IsolationMode,
    pub muse_url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AddAccountInput {
    pub label: String,
    pub display_name: Option<String>,
    pub email: Option<String>,
    pub group_id: Option<String>,
    pub notes: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SessionPlan {
    pub account_id: String,
    pub profile_id: String,
    pub profile_bytes: Vec<u8>,
    pub profile_dir_name: String,
    pub url: String,
    pub isolation_mode: IsolationMode,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RemovedSession {
    pub account_id: String,
    pub profile_id: String,
    pub profile_bytes: Vec<u8>,
    pub profile_dir_name: String,
}

struct VaultKey {
    key: [u8; 32],
}

impl Drop for VaultKey {
    fn drop(&mut self) {
        self.key.fill(0);
    }
}

pub struct AccountManager {
    conn: Connection,
    vault_key: Option<VaultKey>,
}

impl AccountManager {
    pub fn open(path: impl AsRef<Path>) -> CoreResult<Self> {
        let conn = Connection::open(path)?;
        Self::from_connection(conn)
    }

    pub fn open_in_memory() -> CoreResult<Self> {
        let conn = Connection::open_in_memory()?;
        Self::from_connection(conn)
    }

    fn from_connection(conn: Connection) -> CoreResult<Self> {
        conn.execute_batch(
            "PRAGMA foreign_keys = ON;\n             PRAGMA journal_mode = WAL;\n             PRAGMA synchronous = NORMAL;",
        )?;
        let mut manager = Self {
            conn,
            vault_key: None,
        };
        manager.migrate()?;
        Ok(manager)
    }

    pub fn schema_version(&self) -> CoreResult<i64> {
        let version: Option<i64> = self
            .conn
            .query_row(
                "SELECT version FROM schema_migrations ORDER BY version DESC LIMIT 1",
                [],
                |row| row.get(0),
            )
            .optional()?;
        Ok(version.unwrap_or(0))
    }

    fn migrate(&mut self) -> CoreResult<()> {
        self.conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS schema_migrations (
                version INTEGER PRIMARY KEY,
                applied_at INTEGER NOT NULL
            );",
        )?;
        if self.schema_version()? >= SCHEMA_VERSION {
            return Ok(());
        }
        let now = now_ts();
        self.conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS account_groups (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL UNIQUE COLLATE NOCASE,
                color TEXT NOT NULL DEFAULT '#526FE5',
                created_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS accounts (
                id TEXT PRIMARY KEY,
                label TEXT NOT NULL UNIQUE COLLATE NOCASE,
                display_name TEXT NOT NULL DEFAULT '',
                email_masked TEXT,
                email_ciphertext TEXT,
                group_id TEXT REFERENCES account_groups(id) ON DELETE SET NULL,
                notes_ciphertext TEXT,
                profile_id TEXT NOT NULL UNIQUE,
                auth_status TEXT NOT NULL DEFAULT 'needs_login',
                session_status TEXT NOT NULL DEFAULT 'needs_login',
                last_login_at INTEGER,
                last_active_at INTEGER,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS account_metadata (
                account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
                key TEXT NOT NULL,
                value TEXT NOT NULL,
                PRIMARY KEY (account_id, key)
            );
            CREATE TABLE IF NOT EXISTS session_metadata (
                account_id TEXT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
                profile_id TEXT NOT NULL,
                profile_dir_name TEXT NOT NULL,
                session_status TEXT NOT NULL DEFAULT 'needs_login',
                last_opened_at INTEGER,
                last_confirmed_login_at INTEGER,
                expires_hint_at INTEGER
            );
            CREATE TABLE IF NOT EXISTS activity_logs (
                id TEXT PRIMARY KEY,
                account_id TEXT REFERENCES accounts(id) ON DELETE SET NULL,
                event_type TEXT NOT NULL,
                message TEXT NOT NULL,
                created_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS application_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );",
        )?;
        self.set_setting_raw("auto_lock_minutes", "15")?;
        self.set_setting_raw("session_timeout_minutes", "0")?;
        self.set_setting_raw("theme", "system")?;
        self.conn.execute(
            "INSERT OR IGNORE INTO schema_migrations(version, applied_at) VALUES (?1, ?2)",
            params![SCHEMA_VERSION, now],
        )?;
        Ok(())
    }

    pub fn setup_passphrase(&mut self, passphrase: &str) -> CoreResult<()> {
        validate_passphrase(passphrase)?;
        if self.passphrase_set()? {
            return Err(CoreError::Validation(
                "passphrase sudah dibuat; gunakan unlock".into(),
            ));
        }
        let mut salt = [0u8; 16];
        OsRng.fill_bytes(&mut salt);
        let key = derive_key(passphrase, &salt)?;
        let verifier = encrypt_string(&key, VAULT_VERIFIER)?;
        self.set_setting_raw("vault_salt", &BASE64.encode(salt))?;
        self.set_setting_raw("vault_verifier", &verifier)?;
        self.vault_key = Some(key);
        self.log(None, "security", "Passphrase aplikasi dibuat dan vault terbuka")?;
        Ok(())
    }

    pub fn unlock(&mut self, passphrase: &str) -> CoreResult<()> {
        let salt_b64 = self
            .get_setting_raw("vault_salt")?
            .ok_or(CoreError::VaultNotSetup)?;
        let verifier = self
            .get_setting_raw("vault_verifier")?
            .ok_or(CoreError::VaultNotSetup)?;
        let salt = BASE64
            .decode(salt_b64)
            .map_err(|e| CoreError::Crypto(e.to_string()))?;
        let key = derive_key(passphrase, &salt)?;
        let plain = decrypt_string(&key, &verifier)?;
        if plain != VAULT_VERIFIER {
            return Err(CoreError::Crypto("passphrase salah".into()));
        }
        self.vault_key = Some(key);
        self.log(None, "security", "Vault aplikasi dibuka")?;
        Ok(())
    }

    pub fn lock(&mut self) -> CoreResult<()> {
        self.vault_key = None;
        self.log(None, "security", "Vault aplikasi dikunci")?;
        Ok(())
    }

    pub fn passphrase_set(&self) -> CoreResult<bool> {
        Ok(self.get_setting_raw("vault_verifier")?.is_some())
    }

    pub fn is_unlocked(&self) -> bool {
        self.vault_key.is_some()
    }

    pub fn security_status(&self) -> CoreResult<SecurityStatus> {
        Ok(SecurityStatus {
            passphrase_set: self.passphrase_set()?,
            unlocked: self.is_unlocked(),
            sensitive_fields_encrypted: true,
            database_encryption:
                "Field sensitif dienkripsi AES-256-GCM; file SQLite belum memakai SQLCipher"
                    .into(),
            stores_muse_passwords: false,
            imports_session_cookies: false,
        })
    }

    pub fn bootstrap(&mut self, platform_os: &str) -> CoreResult<Bootstrap> {
        self.apply_session_timeouts(now_ts())?;
        Ok(Bootstrap {
            accounts: self.list_accounts(None, None, None)?,
            groups: self.list_groups()?,
            settings: self.settings()?,
            logs: self.list_logs(50)?,
            security: self.security_status()?,
            platform_isolation_mode: isolation_mode_for_platform(platform_os),
            muse_url: MUSE_URL.into(),
        })
    }

    pub fn settings(&self) -> CoreResult<AppSettings> {
        Ok(AppSettings {
            active_account_id: self.get_setting_raw("active_account_id")?,
            auto_lock_minutes: self
                .get_setting_raw("auto_lock_minutes")?
                .and_then(|v| v.parse().ok())
                .unwrap_or(15),
            session_timeout_minutes: self
                .get_setting_raw("session_timeout_minutes")?
                .and_then(|v| v.parse().ok())
                .unwrap_or(0),
            theme: self
                .get_setting_raw("theme")?
                .unwrap_or_else(|| "system".into()),
        })
    }

    pub fn update_settings(
        &mut self,
        auto_lock_minutes: i64,
        session_timeout_minutes: i64,
        theme: &str,
    ) -> CoreResult<AppSettings> {
        if !(1..=240).contains(&auto_lock_minutes) {
            return Err(CoreError::Validation(
                "auto-lock harus 1 sampai 240 menit".into(),
            ));
        }
        if !(0..=10080).contains(&session_timeout_minutes) {
            return Err(CoreError::Validation(
                "session timeout harus 0 sampai 10080 menit".into(),
            ));
        }
        if !matches!(theme, "light" | "dark" | "system") {
            return Err(CoreError::Validation("theme tidak valid".into()));
        }
        self.set_setting_raw("auto_lock_minutes", &auto_lock_minutes.to_string())?;
        self.set_setting_raw(
            "session_timeout_minutes",
            &session_timeout_minutes.to_string(),
        )?;
        self.set_setting_raw("theme", theme)?;
        self.log(None, "settings", "Pengaturan aplikasi diperbarui")?;
        self.settings()
    }

    pub fn create_group(&mut self, name: &str, color: &str) -> CoreResult<AccountGroup> {
        let name = name.trim();
        if name.is_empty() || name.chars().count() > 60 {
            return Err(CoreError::Validation(
                "nama grup wajib diisi dan maksimal 60 karakter".into(),
            ));
        }
        let color = if color.trim().is_empty() {
            "#526FE5"
        } else {
            color.trim()
        };
        let group = AccountGroup {
            id: Uuid::new_v4().to_string(),
            name: name.to_string(),
            color: color.to_string(),
            created_at: now_ts(),
        };
        self.conn.execute(
            "INSERT INTO account_groups(id, name, color, created_at) VALUES (?1, ?2, ?3, ?4)",
            params![group.id, group.name, group.color, group.created_at],
        )?;
        self.log(None, "group", &format!("Grup {} dibuat", group.name))?;
        Ok(group)
    }

    pub fn list_groups(&self) -> CoreResult<Vec<AccountGroup>> {
        let mut stmt = self
            .conn
            .prepare("SELECT id, name, color, created_at FROM account_groups ORDER BY name COLLATE NOCASE")?;
        let rows = stmt.query_map([], |row| {
            Ok(AccountGroup {
                id: row.get(0)?,
                name: row.get(1)?,
                color: row.get(2)?,
                created_at: row.get(3)?,
            })
        })?;
        let mut groups = Vec::new();
        for row in rows {
            groups.push(row?);
        }
        Ok(groups)
    }

    pub fn delete_group(&mut self, group_id: &str) -> CoreResult<()> {
        let changed = self
            .conn
            .execute("DELETE FROM account_groups WHERE id = ?1", params![group_id])?;
        if changed == 0 {
            return Err(CoreError::NotFound("grup tidak ditemukan".into()));
        }
        self.log(None, "group", "Grup dihapus")?;
        Ok(())
    }

    pub fn add_account(&mut self, input: AddAccountInput) -> CoreResult<AccountSummary> {
        let label = input.label.trim();
        if label.is_empty() || label.chars().count() > 80 {
            return Err(CoreError::Validation(
                "label wajib diisi dan maksimal 80 karakter".into(),
            ));
        }
        let email = input
            .email
            .as_deref()
            .map(str::trim)
            .filter(|v| !v.is_empty())
            .map(|v| v.to_string());
        if let Some(email) = &email {
            validate_email(email)?;
        }
        let notes = input
            .notes
            .as_deref()
            .map(str::trim)
            .filter(|v| !v.is_empty())
            .map(|v| v.to_string());
        if (email.is_some() || notes.is_some()) && self.vault_key.is_none() {
            return Err(CoreError::VaultLocked);
        }
        if let Some(group_id) = &input.group_id {
            self.ensure_group_exists(group_id)?;
        }
        let id = Uuid::new_v4();
        let profile_id = Uuid::new_v4();
        let now = now_ts();
        let email_ciphertext = match (&email, &self.vault_key) {
            (Some(email), Some(key)) => Some(encrypt_string(key, email)?),
            _ => None,
        };
        let notes_ciphertext = match (&notes, &self.vault_key) {
            (Some(notes), Some(key)) => Some(encrypt_string(key, notes)?),
            _ => None,
        };
        self.conn.execute(
            "INSERT INTO accounts(
                id, label, display_name, email_masked, email_ciphertext, group_id,
                notes_ciphertext, profile_id, auth_status, session_status,
                last_login_at, last_active_at, created_at, updated_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, 'needs_login', 'needs_login', NULL, NULL, ?9, ?9)",
            params![
                id.to_string(),
                label,
                input.display_name.unwrap_or_default().trim(),
                email.as_deref().map(mask_email),
                email_ciphertext,
                input.group_id,
                notes_ciphertext,
                profile_id.to_string(),
                now
            ],
        )?;
        self.conn.execute(
            "INSERT INTO session_metadata(account_id, profile_id, profile_dir_name, session_status)
             VALUES (?1, ?2, ?3, 'needs_login')",
            params![id.to_string(), profile_id.to_string(), profile_dir_name(&id)],
        )?;
        self.log(
            Some(&id.to_string()),
            "account",
            &format!("Akun {} ditambahkan", label),
        )?;
        self.get_account_summary(&id.to_string())
    }

    pub fn list_accounts(
        &self,
        search: Option<&str>,
        group_id: Option<&str>,
        session_status: Option<&SessionStatus>,
    ) -> CoreResult<Vec<AccountSummary>> {
        let active_id = self.get_setting_raw("active_account_id")?;
        let mut stmt = self.conn.prepare(
            "SELECT a.id, a.label, a.display_name, a.email_masked, a.group_id, g.name,
                    a.auth_status, a.session_status, a.last_login_at, a.last_active_at,
                    a.created_at, a.updated_at, a.profile_id
             FROM accounts a
             LEFT JOIN account_groups g ON g.id = a.group_id
             ORDER BY a.label COLLATE NOCASE",
        )?;
        let rows = stmt.query_map([], |row| summary_from_row(row, active_id.as_deref()))?;
        let mut accounts = Vec::new();
        for row in rows {
            let account = row?;
            if let Some(group_id) = group_id {
                if account.group_id.as_deref() != Some(group_id) {
                    continue;
                }
            }
            if let Some(status) = session_status {
                if &account.session_status != status {
                    continue;
                }
            }
            if let Some(search) = search.map(str::trim).filter(|v| !v.is_empty()) {
                let needle = search.to_lowercase();
                let haystack = format!(
                    "{} {} {} {}",
                    account.label,
                    account.display_name,
                    account.email_masked.clone().unwrap_or_default(),
                    account.group_name.clone().unwrap_or_default()
                )
                .to_lowercase();
                if !haystack.contains(&needle) {
                    continue;
                }
            }
            accounts.push(account);
        }
        Ok(accounts)
    }

    pub fn get_account_summary(&self, account_id: &str) -> CoreResult<AccountSummary> {
        let active_id = self.get_setting_raw("active_account_id")?;
        let account = self
            .conn
            .query_row(
                "SELECT a.id, a.label, a.display_name, a.email_masked, a.group_id, g.name,
                        a.auth_status, a.session_status, a.last_login_at, a.last_active_at,
                        a.created_at, a.updated_at, a.profile_id
                 FROM accounts a
                 LEFT JOIN account_groups g ON g.id = a.group_id
                 WHERE a.id = ?1",
                params![account_id],
                |row| summary_from_row(row, active_id.as_deref()),
            )
            .optional()?;
        account.ok_or_else(|| CoreError::NotFound("akun tidak ditemukan".into()))
    }

    pub fn get_account_details(
        &self,
        account_id: &str,
        platform_os: &str,
    ) -> CoreResult<AccountDetails> {
        let summary = self.get_account_summary(account_id)?;
        let (email_ciphertext, notes_ciphertext): (Option<String>, Option<String>) = self
            .conn
            .query_row(
                "SELECT email_ciphertext, notes_ciphertext FROM accounts WHERE id = ?1",
                params![account_id],
                |row| Ok((row.get(0)?, row.get(1)?)),
            )?;
        let sensitive_locked = self.vault_key.is_none()
            && (email_ciphertext.is_some() || notes_ciphertext.is_some());
        let (email, notes) = match &self.vault_key {
            Some(key) => (
                email_ciphertext
                    .as_deref()
                    .map(|v| decrypt_string(key, v))
                    .transpose()?,
                notes_ciphertext
                    .as_deref()
                    .map(|v| decrypt_string(key, v))
                    .transpose()?,
            ),
            None => (None, None),
        };
        let id = Uuid::parse_str(account_id)
            .map_err(|e| CoreError::Validation(e.to_string()))?;
        Ok(AccountDetails {
            summary,
            email,
            notes,
            sensitive_locked,
            profile_dir_name: profile_dir_name(&id),
            isolation_mode: isolation_mode_for_platform(platform_os),
        })
    }

    pub fn update_account_label(
        &mut self,
        account_id: &str,
        label: &str,
        display_name: &str,
    ) -> CoreResult<AccountSummary> {
        let label = label.trim();
        if label.is_empty() || label.chars().count() > 80 {
            return Err(CoreError::Validation(
                "label wajib diisi dan maksimal 80 karakter".into(),
            ));
        }
        let changed = self.conn.execute(
            "UPDATE accounts SET label = ?1, display_name = ?2, updated_at = ?3 WHERE id = ?4",
            params![label, display_name.trim(), now_ts(), account_id],
        )?;
        if changed == 0 {
            return Err(CoreError::NotFound("akun tidak ditemukan".into()));
        }
        self.log(Some(account_id), "account", "Label akun diperbarui")?;
        self.get_account_summary(account_id)
    }

    pub fn set_account_group(
        &mut self,
        account_id: &str,
        group_id: Option<&str>,
    ) -> CoreResult<AccountSummary> {
        if let Some(group_id) = group_id {
            self.ensure_group_exists(group_id)?;
        }
        let changed = self.conn.execute(
            "UPDATE accounts SET group_id = ?1, updated_at = ?2 WHERE id = ?3",
            params![group_id, now_ts(), account_id],
        )?;
        if changed == 0 {
            return Err(CoreError::NotFound("akun tidak ditemukan".into()));
        }
        self.log(Some(account_id), "account", "Grup akun diperbarui")?;
        self.get_account_summary(account_id)
    }

    pub fn update_account_notes(
        &mut self,
        account_id: &str,
        notes: Option<&str>,
    ) -> CoreResult<()> {
        let notes = notes.map(str::trim).filter(|v| !v.is_empty());
        let ciphertext = match notes {
            Some(notes) => {
                let key = self.vault_key.as_ref().ok_or(CoreError::VaultLocked)?;
                Some(encrypt_string(key, notes)?)
            }
            None => None,
        };
        let changed = self.conn.execute(
            "UPDATE accounts SET notes_ciphertext = ?1, updated_at = ?2 WHERE id = ?3",
            params![ciphertext, now_ts(), account_id],
        )?;
        if changed == 0 {
            return Err(CoreError::NotFound("akun tidak ditemukan".into()));
        }
        self.log(Some(account_id), "account", "Catatan akun diperbarui")?;
        Ok(())
    }

    pub fn delete_account(&mut self, account_id: &str) -> CoreResult<RemovedSession> {
        let summary = self.get_account_summary(account_id)?;
        let removed = RemovedSession {
            account_id: account_id.to_string(),
            profile_id: summary.profile_id.clone(),
            profile_bytes: profile_bytes(&summary.profile_id)?,
            profile_dir_name: profile_dir_name(
                &Uuid::parse_str(account_id)
                    .map_err(|e| CoreError::Validation(e.to_string()))?,
            ),
        };
        self.conn
            .execute("DELETE FROM accounts WHERE id = ?1", params![account_id])?;
        if self.get_setting_raw("active_account_id")?.as_deref() == Some(account_id) {
            self.conn.execute(
                "DELETE FROM application_settings WHERE key = 'active_account_id'",
                [],
            )?;
        }
        self.log(None, "account", &format!("Akun {} dihapus", summary.label))?;
        Ok(removed)
    }

    pub fn set_active_account(&mut self, account_id: &str) -> CoreResult<AccountSummary> {
        let summary = self.get_account_summary(account_id)?;
        self.set_setting_raw("active_account_id", account_id)?;
        self.conn.execute(
            "UPDATE accounts SET last_active_at = ?1, updated_at = ?1 WHERE id = ?2",
            params![now_ts(), account_id],
        )?;
        self.log(
            Some(account_id),
            "session",
            &format!("Akun aktif diganti ke {}", summary.label),
        )?;
        self.get_account_summary(account_id)
    }

    pub fn session_plan(&mut self, account_id: &str, platform_os: &str) -> CoreResult<SessionPlan> {
        let mode = isolation_mode_for_platform(platform_os);
        if mode == IsolationMode::UnsupportedShared {
            return Err(CoreError::Validation(
                "isolasi sesi webview tidak didukung di platform ini".into(),
            ));
        }
        let summary = self.get_account_summary(account_id)?;
        let now = now_ts();
        self.conn.execute(
            "UPDATE accounts SET last_active_at = ?1, updated_at = ?1,
                session_status = CASE WHEN session_status = 'removed' THEN 'needs_login' ELSE session_status END
             WHERE id = ?2",
            params![now, account_id],
        )?;
        self.conn.execute(
            "UPDATE session_metadata SET last_opened_at = ?1,
                session_status = CASE WHEN session_status = 'removed' THEN 'needs_login' ELSE session_status END
             WHERE account_id = ?2",
            params![now, account_id],
        )?;
        self.set_setting_raw("active_account_id", account_id)?;
        self.log(
            Some(account_id),
            "session",
            &format!("Jendela Muse resmi dibuka untuk {}", summary.label),
        )?;
        let id = Uuid::parse_str(account_id)
            .map_err(|e| CoreError::Validation(e.to_string()))?;
        Ok(SessionPlan {
            account_id: account_id.to_string(),
            profile_id: summary.profile_id.clone(),
            profile_bytes: profile_bytes(&summary.profile_id)?,
            profile_dir_name: profile_dir_name(&id),
            url: MUSE_URL.into(),
            isolation_mode: mode,
        })
    }

    pub fn mark_login_confirmed(
        &mut self,
        account_id: &str,
        profile_id: &str,
    ) -> CoreResult<AccountSummary> {
        let summary = self.get_account_summary(account_id)?;
        if summary.profile_id != profile_id {
            return Err(CoreError::Validation(
                "profile_id tidak cocok dengan akun; sesi ditolak".into(),
            ));
        }
        let now = now_ts();
        self.conn.execute(
            "UPDATE accounts SET auth_status = 'confirmed_by_user',
                session_status = 'active_confirmed_by_user', last_login_at = ?1,
                last_active_at = ?1, updated_at = ?1 WHERE id = ?2",
            params![now, account_id],
        )?;
        self.conn.execute(
            "UPDATE session_metadata SET session_status = 'active_confirmed_by_user',
                last_confirmed_login_at = ?1 WHERE account_id = ?2",
            params![now, account_id],
        )?;
        self.log(
            Some(account_id),
            "session",
            "Login dikonfirmasi manual oleh pengguna",
        )?;
        self.get_account_summary(account_id)
    }

    pub fn mark_logged_out(&mut self, account_id: &str) -> CoreResult<AccountSummary> {
        let changed = self.conn.execute(
            "UPDATE accounts SET auth_status = 'logged_out', session_status = 'needs_login', updated_at = ?1 WHERE id = ?2",
            params![now_ts(), account_id],
        )?;
        if changed == 0 {
            return Err(CoreError::NotFound("akun tidak ditemukan".into()));
        }
        self.conn.execute(
            "UPDATE session_metadata SET session_status = 'needs_login' WHERE account_id = ?1",
            params![account_id],
        )?;
        self.log(Some(account_id), "session", "Akun ditandai logout")?;
        self.get_account_summary(account_id)
    }

    pub fn remove_session(&mut self, account_id: &str) -> CoreResult<RemovedSession> {
        let summary = self.get_account_summary(account_id)?;
        self.conn.execute(
            "UPDATE accounts SET auth_status = 'needs_login', session_status = 'removed', updated_at = ?1 WHERE id = ?2",
            params![now_ts(), account_id],
        )?;
        self.conn.execute(
            "UPDATE session_metadata SET session_status = 'removed', last_confirmed_login_at = NULL WHERE account_id = ?1",
            params![account_id],
        )?;
        self.log(Some(account_id), "session", "Sesi akun dihapus dari aplikasi")?;
        Ok(RemovedSession {
            account_id: account_id.to_string(),
            profile_id: summary.profile_id.clone(),
            profile_bytes: profile_bytes(&summary.profile_id)?,
            profile_dir_name: profile_dir_name(
                &Uuid::parse_str(account_id)
                    .map_err(|e| CoreError::Validation(e.to_string()))?,
            ),
        })
    }

    pub fn apply_session_timeouts(&mut self, now: i64) -> CoreResult<usize> {
        let timeout = self.settings()?.session_timeout_minutes;
        if timeout <= 0 {
            return Ok(0);
        }
        let cutoff = now - timeout * 60;
        let changed = self.conn.execute(
            "UPDATE accounts SET session_status = 'expired', updated_at = ?1
             WHERE session_status = 'active_confirmed_by_user'
               AND COALESCE(last_active_at, 0) < ?2",
            params![now, cutoff],
        )?;
        if changed > 0 {
            self.conn.execute(
                "UPDATE session_metadata SET session_status = 'expired'
                 WHERE account_id IN (
                    SELECT id FROM accounts WHERE session_status = 'expired'
                 )",
                [],
            )?;
        }
        Ok(changed)
    }

    pub fn list_logs(&self, limit: i64) -> CoreResult<Vec<ActivityLog>> {
        let mut stmt = self.conn.prepare(
            "SELECT id, account_id, event_type, message, created_at
             FROM activity_logs ORDER BY created_at DESC LIMIT ?1",
        )?;
        let rows = stmt.query_map(params![limit], |row| {
            Ok(ActivityLog {
                id: row.get(0)?,
                account_id: row.get(1)?,
                event_type: row.get(2)?,
                message: row.get(3)?,
                created_at: row.get(4)?,
            })
        })?;
        let mut logs = Vec::new();
        for row in rows {
            logs.push(row?);
        }
        Ok(logs)
    }

    pub fn export_metadata_json(&self) -> CoreResult<String> {
        #[derive(Serialize)]
        struct Export {
            accounts: Vec<AccountSummary>,
            groups: Vec<AccountGroup>,
            settings: AppSettings,
            exported_at: i64,
            note: String,
        }
        let export = Export {
            accounts: self.list_accounts(None, None, None)?,
            groups: self.list_groups()?,
            settings: self.settings()?,
            exported_at: now_ts(),
            note: "Ekspor hanya metadata tersamar; password, cookie, dan token Muse tidak diekspor".into(),
        };
        Ok(serde_json::to_string_pretty(&export)?)
    }

    fn ensure_group_exists(&self, group_id: &str) -> CoreResult<()> {
        let exists: Option<String> = self
            .conn
            .query_row(
                "SELECT id FROM account_groups WHERE id = ?1",
                params![group_id],
                |row| row.get(0),
            )
            .optional()?;
        if exists.is_none() {
            return Err(CoreError::NotFound("grup tidak ditemukan".into()));
        }
        Ok(())
    }

    fn get_setting_raw(&self, key: &str) -> CoreResult<Option<String>> {
        let value: Option<String> = self
            .conn
            .query_row(
                "SELECT value FROM application_settings WHERE key = ?1",
                params![key],
                |row| row.get(0),
            )
            .optional()?;
        Ok(value)
    }

    fn set_setting_raw(&self, key: &str, value: &str) -> CoreResult<()> {
        self.conn.execute(
            "INSERT INTO application_settings(key, value) VALUES (?1, ?2)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            params![key, value],
        )?;
        Ok(())
    }

    fn log(
        &self,
        account_id: Option<&str>,
        event_type: &str,
        message: &str,
    ) -> CoreResult<()> {
        self.conn.execute(
            "INSERT INTO activity_logs(id, account_id, event_type, message, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5)",
            params![
                Uuid::new_v4().to_string(),
                account_id,
                event_type,
                message,
                now_ts()
            ],
        )?;
        Ok(())
    }
}

fn summary_from_row(row: &Row<'_>, active_id: Option<&str>) -> rusqlite::Result<AccountSummary> {
    let id: String = row.get(0)?;
    Ok(AccountSummary {
        is_active: active_id == Some(id.as_str()),
        id,
        label: row.get(1)?,
        display_name: row.get(2)?,
        email_masked: row.get(3)?,
        group_id: row.get(4)?,
        group_name: row.get(5)?,
        auth_status: AuthStatus::from_str(&row.get::<_, String>(6)?),
        session_status: SessionStatus::from_str(&row.get::<_, String>(7)?),
        last_login_at: row.get(8)?,
        last_active_at: row.get(9)?,
        created_at: row.get(10)?,
        updated_at: row.get(11)?,
        profile_id: row.get(12)?,
    })
}

fn now_ts() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

fn profile_dir_name(account_id: &Uuid) -> String {
    format!("account-{account_id}")
}

fn profile_bytes(profile_id: &str) -> CoreResult<Vec<u8>> {
    let uuid = Uuid::parse_str(profile_id)
        .map_err(|e| CoreError::Validation(e.to_string()))?;
    Ok(uuid.as_bytes().to_vec())
}

fn validate_passphrase(passphrase: &str) -> CoreResult<()> {
    if passphrase.chars().count() < 8 {
        return Err(CoreError::Validation(
            "passphrase minimal 8 karakter".into(),
        ));
    }
    Ok(())
}

fn validate_email(email: &str) -> CoreResult<()> {
    let mut parts = email.split('@');
    let local = parts.next().unwrap_or_default();
    let domain = parts.next().unwrap_or_default();
    if parts.next().is_some()
        || local.is_empty()
        || domain.is_empty()
        || !domain.contains('.')
        || email.contains(char::is_whitespace)
    {
        return Err(CoreError::Validation("format email tidak valid".into()));
    }
    Ok(())
}

pub fn mask_email(email: &str) -> String {
    let mut parts = email.split('@');
    let local = parts.next().unwrap_or_default();
    let domain = parts.next().unwrap_or_default();
    if local.is_empty() || domain.is_empty() {
        return "***".into();
    }
    let first = local.chars().next().unwrap_or('*');
    format!("{first}***@{domain}")
}

fn derive_key(passphrase: &str, salt: &[u8]) -> CoreResult<VaultKey> {
    let mut key = [0u8; 32];
    Argon2::default()
        .hash_password_into(passphrase.as_bytes(), salt, &mut key)
        .map_err(|e| CoreError::Crypto(e.to_string()))?;
    Ok(VaultKey { key })
}

fn encrypt_string(key: &VaultKey, plaintext: &str) -> CoreResult<String> {
    let cipher = Aes256Gcm::new_from_slice(&key.key)
        .map_err(|e| CoreError::Crypto(e.to_string()))?;
    let mut nonce_bytes = [0u8; 12];
    OsRng.fill_bytes(&mut nonce_bytes);
    let nonce = Nonce::from_slice(&nonce_bytes);
    let ciphertext = cipher
        .encrypt(nonce, plaintext.as_bytes())
        .map_err(|e| CoreError::Crypto(e.to_string()))?;
    let mut combined = Vec::with_capacity(nonce_bytes.len() + ciphertext.len());
    combined.extend_from_slice(&nonce_bytes);
    combined.extend_from_slice(&ciphertext);
    Ok(BASE64.encode(combined))
}

fn decrypt_string(key: &VaultKey, encoded: &str) -> CoreResult<String> {
    let combined = BASE64
        .decode(encoded)
        .map_err(|e| CoreError::Crypto(e.to_string()))?;
    if combined.len() <= 12 {
        return Err(CoreError::Crypto("ciphertext terlalu pendek".into()));
    }
    let (nonce_bytes, ciphertext) = combined.split_at(12);
    let cipher = Aes256Gcm::new_from_slice(&key.key)
        .map_err(|e| CoreError::Crypto(e.to_string()))?;
    let plaintext = cipher
        .decrypt(Nonce::from_slice(nonce_bytes), ciphertext)
        .map_err(|e| CoreError::Crypto(e.to_string()))?;
    String::from_utf8(plaintext).map_err(|e| CoreError::Crypto(e.to_string()))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn manager_with_vault() -> AccountManager {
        let mut manager = AccountManager::open_in_memory().unwrap();
        manager.setup_passphrase("passphrase-test").unwrap();
        manager
    }

    fn add(manager: &mut AccountManager, label: &str) -> AccountSummary {
        manager
            .add_account(AddAccountInput {
                label: label.into(),
                display_name: Some(label.into()),
                email: Some(format!("{}@example.com", label.to_lowercase())),
                group_id: None,
                notes: Some("catatan test".into()),
            })
            .unwrap()
    }

    #[test]
    fn add_switch_and_delete_accounts() {
        let mut manager = manager_with_vault();
        let first = add(&mut manager, "Utama");
        let second = add(&mut manager, "Cadangan");
        assert_eq!(manager.list_accounts(None, None, None).unwrap().len(), 2);

        let active = manager.set_active_account(&second.id).unwrap();
        assert!(active.is_active);
        assert_eq!(
            manager.settings().unwrap().active_account_id.as_deref(),
            Some(second.id.as_str())
        );

        manager.delete_account(&first.id).unwrap();
        assert_eq!(manager.list_accounts(None, None, None).unwrap().len(), 1);
    }

    #[test]
    fn session_isolation_rejects_wrong_profile() {
        let mut manager = manager_with_vault();
        let first = add(&mut manager, "Satu");
        let second = add(&mut manager, "Dua");
        let err = manager
            .mark_login_confirmed(&first.id, &second.profile_id)
            .unwrap_err();
        assert!(err.to_string().contains("profile_id tidak cocok"));

        let confirmed = manager
            .mark_login_confirmed(&first.id, &first.profile_id)
            .unwrap();
        assert_eq!(confirmed.session_status, SessionStatus::ActiveConfirmedByUser);
    }

    #[test]
    fn encryption_roundtrip_and_wrong_passphrase() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("accounts.db");
        let account_id;
        {
            let mut manager = AccountManager::open(&path).unwrap();
            manager.setup_passphrase("passphrase-benar").unwrap();
            let account = add(&mut manager, "Rahasia");
            account_id = account.id;
            let details = manager.get_account_details(&account_id, "linux").unwrap();
            assert_eq!(details.email.as_deref(), Some("rahasia@example.com"));
            assert_eq!(details.notes.as_deref(), Some("catatan test"));
        }
        {
            let mut manager = AccountManager::open(&path).unwrap();
            let details = manager.get_account_details(&account_id, "linux").unwrap();
            assert!(details.sensitive_locked);
            assert!(details.email.is_none());
            assert!(manager.unlock("passphrase-salah").is_err());
            manager.unlock("passphrase-benar").unwrap();
            let details = manager.get_account_details(&account_id, "linux").unwrap();
            assert_eq!(details.email.as_deref(), Some("rahasia@example.com"));
        }
    }

    #[test]
    fn validation_and_duplicate_label_are_rejected() {
        let mut manager = manager_with_vault();
        add(&mut manager, "Utama");
        let duplicate = manager.add_account(AddAccountInput {
            label: "utama".into(),
            display_name: None,
            email: None,
            group_id: None,
            notes: None,
        });
        assert!(duplicate.is_err());

        let invalid = manager.add_account(AddAccountInput {
            label: "Baru".into(),
            display_name: None,
            email: Some("bukan-email".into()),
            group_id: None,
            notes: None,
        });
        assert!(invalid.is_err());
    }

    #[test]
    fn logout_remove_session_and_persistence() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("accounts.db");
        let account_id;
        {
            let mut manager = AccountManager::open(&path).unwrap();
            manager.setup_passphrase("passphrase-test").unwrap();
            let account = add(&mut manager, "Persist");
            account_id = account.id.clone();
            manager
                .mark_login_confirmed(&account.id, &account.profile_id)
                .unwrap();
            let logged_out = manager.mark_logged_out(&account.id).unwrap();
            assert_eq!(logged_out.session_status, SessionStatus::NeedsLogin);
            let removed = manager.remove_session(&account.id).unwrap();
            assert_eq!(removed.profile_id, account.profile_id);
            assert_eq!(manager.schema_version().unwrap(), 1);
        }
        {
            let manager = AccountManager::open(&path).unwrap();
            let accounts = manager.list_accounts(None, None, None).unwrap();
            assert_eq!(accounts.len(), 1);
            assert_eq!(accounts[0].id, account_id);
            assert_eq!(accounts[0].session_status, SessionStatus::Removed);
        }
    }

    #[test]
    fn platform_isolation_modes_are_explicit() {
        assert_eq!(
            isolation_mode_for_platform("windows"),
            IsolationMode::ProfileIdentifier
        );
        assert_eq!(
            isolation_mode_for_platform("linux"),
            IsolationMode::DataDirectory
        );
        assert_eq!(
            isolation_mode_for_platform("android"),
            IsolationMode::UnsupportedShared
        );
    }
}
