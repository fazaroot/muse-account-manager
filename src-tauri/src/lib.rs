use muse_account_core::{
    AccountDetails, AccountGroup, AccountManager, AccountSummary, AddAccountInput, Bootstrap,
    RemovedSession, SessionPlan, MUSE_URL,
};
use serde::{Deserialize, Serialize};
use std::{
    path::PathBuf,
    sync::Mutex,
    time::Duration,
};
use tauri::{AppHandle, Manager, State, WebviewUrl, WebviewWindowBuilder};
use url::Url;

struct AppState {
    manager: Mutex<AccountManager>,
    profiles_root: PathBuf,
}

#[derive(Debug, Deserialize)]
struct UpdateLabelInput {
    account_id: String,
    label: String,
    display_name: String,
}

#[derive(Debug, Deserialize)]
struct SetGroupInput {
    account_id: String,
    group_id: Option<String>,
}

#[derive(Debug, Deserialize)]
struct UpdateNotesInput {
    account_id: String,
    notes: Option<String>,
}

#[derive(Debug, Deserialize)]
struct CreateGroupInput {
    name: String,
    color: String,
}

#[derive(Debug, Deserialize)]
struct UpdateSettingsInput {
    auto_lock_minutes: i64,
    session_timeout_minutes: i64,
    theme: String,
}

#[derive(Debug, Serialize)]
struct ConnectionStatus {
    reachable: bool,
    status: Option<u16>,
    url: String,
    message: String,
}

fn platform_os() -> &'static str {
    std::env::consts::OS
}

fn err<T>(result: Result<T, muse_account_core::CoreError>) -> Result<T, String> {
    result.map_err(|e| e.to_string())
}

fn bootstrap_from_state(state: &AppState) -> Result<Bootstrap, String> {
    let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
    err(manager.bootstrap(platform_os()))
}

fn account_window_label(account_id: &str) -> String {
    format!("account-{}", account_id.replace('-', ""))
}

fn profile_array(bytes: &[u8]) -> Result<[u8; 16], String> {
    bytes
        .try_into()
        .map_err(|_| "profile identifier harus 16 byte".to_string())
}

async fn remove_profile_data(app: &AppHandle, state: &AppState, removed: &RemovedSession) -> Result<(), String> {
    if let Some(window) = app.get_webview_window(&account_window_label(&removed.account_id)) {
        let _ = window.close();
    }

    #[cfg(any(windows, target_vendor = "apple"))]
    {
        let identifier = profile_array(&removed.profile_bytes)?;
        app.remove_profile(identifier)
            .await
            .map_err(|e| e.to_string())?;
    }

    #[cfg(target_os = "linux")]
    {
        let path = state.profiles_root.join(&removed.profile_dir_name);
        if path.exists() {
            std::fs::remove_dir_all(path).map_err(|e| e.to_string())?;
        }
    }

    #[cfg(not(any(windows, target_vendor = "apple", target_os = "linux")))]
    {
        let _ = state;
        return Err("penghapusan profil sesi tidak didukung di platform ini".into());
    }

    Ok(())
}

#[tauri::command]
fn bootstrap(state: State<'_, AppState>) -> Result<Bootstrap, String> {
    bootstrap_from_state(&state)
}

#[tauri::command]
fn setup_passphrase(state: State<'_, AppState>, passphrase: String) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.setup_passphrase(&passphrase))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn unlock(state: State<'_, AppState>, passphrase: String) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.unlock(&passphrase))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn lock_app(state: State<'_, AppState>) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.lock())?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn add_account(state: State<'_, AppState>, input: AddAccountInput) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.add_account(input))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn update_account_label(
    state: State<'_, AppState>,
    input: UpdateLabelInput,
) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.update_account_label(&input.account_id, &input.label, &input.display_name))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn set_account_group(state: State<'_, AppState>, input: SetGroupInput) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.set_account_group(&input.account_id, input.group_id.as_deref()))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn update_account_notes(
    state: State<'_, AppState>,
    input: UpdateNotesInput,
) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.update_account_notes(&input.account_id, input.notes.as_deref()))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn set_active_account(state: State<'_, AppState>, account_id: String) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.set_active_account(&account_id))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn create_group(state: State<'_, AppState>, input: CreateGroupInput) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.create_group(&input.name, &input.color))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn delete_group(state: State<'_, AppState>, group_id: String) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.delete_group(&group_id))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn account_details(
    state: State<'_, AppState>,
    account_id: String,
) -> Result<AccountDetails, String> {
    let manager = state.manager.lock().map_err(|e| e.to_string())?;
    err(manager.get_account_details(&account_id, platform_os()))
}

#[tauri::command]
async fn open_account_window(
    app: AppHandle,
    state: State<'_, AppState>,
    account_id: String,
) -> Result<Bootstrap, String> {
    let (summary, plan): (AccountSummary, SessionPlan) = {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        let summary = err(manager.get_account_summary(&account_id))?;
        let plan = err(manager.session_plan(&account_id, platform_os()))?;
        (summary, plan)
    };

    let label = account_window_label(&account_id);
    if let Some(window) = app.get_webview_window(&label) {
        window.show().map_err(|e| e.to_string())?;
        window.set_focus().map_err(|e| e.to_string())?;
        return bootstrap_from_state(&state);
    }

    let url = Url::parse(&plan.url).map_err(|e| e.to_string())?;
    let mut builder = WebviewWindowBuilder::new(&app, label, WebviewUrl::External(url))
        .title(format!("Muse — {}", summary.label))
        .inner_size(1180.0, 820.0)
        .min_inner_size(900.0, 620.0)
        .resizable(true);

    #[cfg(windows)]
    {
        builder = builder
            .profile_identifier(profile_array(&plan.profile_bytes)?)
            .data_directory(state.profiles_root.clone());
    }

    #[cfg(target_vendor = "apple")]
    {
        builder = builder.profile_identifier(profile_array(&plan.profile_bytes)?);
    }

    #[cfg(target_os = "linux")]
    {
        builder = builder.data_directory(state.profiles_root.join(&plan.profile_dir_name));
    }

    #[cfg(not(any(windows, target_vendor = "apple", target_os = "linux")))]
    {
        return Err("isolasi sesi webview tidak didukung di platform ini".into());
    }

    builder.build().map_err(|e| e.to_string())?;
    bootstrap_from_state(&state)
}

#[tauri::command]
fn mark_login_confirmed(
    state: State<'_, AppState>,
    account_id: String,
) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        let summary = err(manager.get_account_summary(&account_id))?;
        err(manager.mark_login_confirmed(&account_id, &summary.profile_id))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn mark_logged_out(state: State<'_, AppState>, account_id: String) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.mark_logged_out(&account_id))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
async fn remove_session(
    app: AppHandle,
    state: State<'_, AppState>,
    account_id: String,
) -> Result<Bootstrap, String> {
    let removed = {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.remove_session(&account_id))?
    };
    remove_profile_data(&app, &state, &removed).await?;
    bootstrap_from_state(&state)
}

#[tauri::command]
async fn delete_account(
    app: AppHandle,
    state: State<'_, AppState>,
    account_id: String,
) -> Result<Bootstrap, String> {
    let removed = {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.remove_session(&account_id))?
    };
    remove_profile_data(&app, &state, &removed).await?;
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.delete_account(&account_id))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn update_settings(
    state: State<'_, AppState>,
    input: UpdateSettingsInput,
) -> Result<Bootstrap, String> {
    {
        let mut manager = state.manager.lock().map_err(|e| e.to_string())?;
        err(manager.update_settings(
            input.auto_lock_minutes,
            input.session_timeout_minutes,
            &input.theme,
        ))?;
    }
    bootstrap_from_state(&state)
}

#[tauri::command]
fn export_metadata(state: State<'_, AppState>) -> Result<String, String> {
    let manager = state.manager.lock().map_err(|e| e.to_string())?;
    err(manager.export_metadata_json())
}

#[tauri::command]
async fn check_connection() -> Result<ConnectionStatus, String> {
    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(8))
        .build()
        .map_err(|e| e.to_string())?;
    match client.get(MUSE_URL).send().await {
        Ok(response) => {
            let status = response.status().as_u16();
            Ok(ConnectionStatus {
                reachable: true,
                status: Some(status),
                url: MUSE_URL.into(),
                message: "muse.ai merespons; status ini tidak membuktikan akun tertentu sudah login".into(),
            })
        }
        Err(error) => Ok(ConnectionStatus {
            reachable: false,
            status: None,
            url: MUSE_URL.into(),
            message: format!("muse.ai tidak terjangkau dari aplikasi: {error}"),
        }),
    }
}

pub fn run() {
    tauri::Builder::default()
        .setup(|app| {
            let data_dir = app.path().app_local_data_dir()?;
            std::fs::create_dir_all(&data_dir)?;
            let profiles_root = data_dir.join("profiles");
            std::fs::create_dir_all(&profiles_root)?;
            let manager = AccountManager::open(data_dir.join("muse-account-manager.db"))?;
            app.manage(AppState {
                manager: Mutex::new(manager),
                profiles_root,
            });
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            bootstrap,
            setup_passphrase,
            unlock,
            lock_app,
            add_account,
            update_account_label,
            set_account_group,
            update_account_notes,
            set_active_account,
            create_group,
            delete_group,
            account_details,
            open_account_window,
            mark_login_confirmed,
            mark_logged_out,
            remove_session,
            delete_account,
            update_settings,
            export_metadata,
            check_connection
        ])
        .run(tauri::generate_context!())
        .expect("error while running Muse Account Manager");
}

#[allow(dead_code)]
fn _type_anchor(_: AccountGroup) {}
