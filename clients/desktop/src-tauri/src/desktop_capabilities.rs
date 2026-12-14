//! Generic Windows adapters. Auth/protocol/Repository decisions stay TypeScript.
use std::collections::BTreeMap;
use tauri::Manager;
use tauri_plugin_global_shortcut::ShortcutState;
use tauri_plugin_notification::NotificationExt;
const MAX_BODY: usize = 6 * 1024 * 1024;
const ORIGIN: &str = "https://localhost:8443";

// The first client release has one server. Keep the IPC transport, WebSocket
// CSP and credential namespaces aligned with the account database boundary.
fn service_url(input: &str) -> Result<reqwest::Url, String> {
    let url = reqwest::Url::parse(input).map_err(|_| "HTTPS request invalid")?;
    if url.origin().ascii_serialization() != ORIGIN
        || !url.path().starts_with("/v1/")
        || !url.username().is_empty()
        || url.password().is_some()
        || url.fragment().is_some()
    {
        return Err("HTTPS request invalid".into());
    }
    if url.query_pairs().any(|(name, _)| {
        matches!(
            name.to_ascii_lowercase().as_str(),
            "token"
                | "access_token"
                | "accesstoken"
                | "refresh_token"
                | "refreshtoken"
                | "password"
                | "credential"
        )
    }) {
        return Err("Credential query forbidden".into());
    }
    Ok(url)
}
#[tauri::command]
pub async fn native_https(
    url: String,
    method: String,
    headers: BTreeMap<String, String>,
    body: Vec<u8>,
) -> Result<(u16, BTreeMap<String, String>, Vec<u8>), String> {
    let url = service_url(&url)?;
    let method =
        reqwest::Method::from_bytes(method.as_bytes()).map_err(|_| "HTTPS method invalid")?;
    if ![
        reqwest::Method::GET,
        reqwest::Method::POST,
        reqwest::Method::PUT,
    ]
    .contains(&method)
        || headers.len() > 16
        || body.len() > MAX_BODY
    {
        return Err("HTTPS request invalid".into());
    }
    let client = reqwest::Client::builder()
        .https_only(true)
        .no_proxy()
        .redirect(reqwest::redirect::Policy::none())
        .timeout(std::time::Duration::from_secs(15))
        .build()
        .map_err(|_| "HTTPS transport unavailable")?;
    let mut request = client.request(method, url).body(body);
    for (name, value) in headers {
        if !["authorization", "content-type", "accept"]
            .contains(&name.to_ascii_lowercase().as_str())
            || value.len() > 8192
            || value.contains(['\r', '\n'])
        {
            return Err("HTTPS headers invalid".into());
        }
        request = request.header(name, value);
    }
    let mut response = request
        .send()
        .await
        .map_err(|_| "HTTPS transport unavailable")?;
    let status = response.status().as_u16();
    if (300..400).contains(&status) {
        return Err("HTTPS redirects forbidden".into());
    }
    let response_headers = response
        .headers()
        .iter()
        .filter(|(k, _)| matches!(k.as_str(), "content-type" | "cache-control" | "retry-after"))
        .filter_map(|(k, v)| {
            v.to_str()
                .ok()
                .map(|v| (k.as_str().to_owned(), v.to_owned()))
        })
        .collect();
    if response
        .content_length()
        .map(|n| n > MAX_BODY as u64)
        .unwrap_or(false)
    {
        return Err("HTTPS response too large".into());
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response
        .chunk()
        .await
        .map_err(|_| "HTTPS transport unavailable")?
    {
        if bytes.len() + chunk.len() > MAX_BODY {
            return Err("HTTPS response too large".into());
        }
        bytes.extend_from_slice(&chunk);
    }
    Ok((status, response_headers, bytes))
}
fn entry(slot: &str) -> Result<keyring::Entry, String> {
    if !slot
        .strip_prefix(ORIGIN)
        .is_some_and(|path| path.starts_with('/'))
        || slot.len() > 240
        || slot.contains(['\r', '\n', '\0'])
    {
        return Err("Credential slot invalid".into());
    }
    #[cfg(not(test))]
    const SERVICE: &str = "io.github.milkychocolate.plugworldim.desktop";
    #[cfg(test)]
    const SERVICE: &str = "io.github.milkychocolate.plugworldim.desktop.tests";
    keyring::Entry::new(SERVICE, slot).map_err(|_| "Secure credential storage unavailable".into())
}
#[tauri::command]
pub fn credential_read(slot: String) -> Result<Option<String>, String> {
    match entry(&slot)?.get_password() {
        Ok(value) => Ok(Some(value)),
        Err(keyring::Error::NoEntry) => Ok(None),
        Err(_) => Err("Secure credential storage unavailable".into()),
    }
}
#[tauri::command]
pub fn credential_write(slot: String, value: String) -> Result<(), String> {
    if value.is_empty() || value.len() > 8192 || value.contains('\0') {
        return Err("Credential value invalid".into());
    }
    entry(&slot)?
        .set_password(&value)
        .map_err(|_| "Secure credential storage unavailable".into())
}
#[tauri::command]
pub fn credential_remove(slot: String) -> Result<(), String> {
    match entry(&slot)?.delete_credential() {
        Ok(()) | Err(keyring::Error::NoEntry) => Ok(()),
        Err(_) => Err("Secure credential storage unavailable".into()),
    }
}
fn appearance_path(app: &tauri::AppHandle) -> Result<std::path::PathBuf, String> {
    Ok(app
        .path()
        .app_data_dir()
        .map_err(|_| "Appearance unavailable")?
        .join("appearance.json"))
}
type Appearance = (String, u8, f64);
fn validate_appearance(value: Appearance) -> Result<Appearance, String> {
    if !matches!(value.0.as_str(), "cold" | "warm")
        || !(14..=22).contains(&value.1)
        || ![0.8, 1.0, 1.2].contains(&value.2)
    {
        return Err("Appearance invalid".into());
    }
    Ok(value)
}

fn load_appearance(path: &std::path::Path) -> Result<Appearance, String> {
    use std::io::Read;
    let file = match std::fs::File::open(path) {
        Ok(file) => file,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => {
            return Ok(("cold".into(), 16, 1.0))
        }
        Err(_) => return Err("Appearance unavailable".into()),
    };
    let mut bytes = Vec::new();
    file.take(65)
        .read_to_end(&mut bytes)
        .map_err(|_| "Appearance unavailable")?;
    if bytes.len() > 64 {
        return Err("Appearance invalid".into());
    }
    validate_appearance(serde_json::from_slice(&bytes).map_err(|_| "Appearance invalid")?)
}

#[tauri::command]
pub fn appearance_load(app: tauri::AppHandle) -> Result<Appearance, String> {
    load_appearance(&appearance_path(&app)?)
}

fn save_appearance(path: &std::path::Path, value: Appearance) -> Result<(), String> {
    let bytes =
        serde_json::to_vec(&validate_appearance(value)?).map_err(|_| "Appearance invalid")?;
    std::fs::create_dir_all(path.parent().ok_or("Appearance unavailable")?)
        .map_err(|_| "Appearance unavailable")?;
    std::fs::write(path, bytes).map_err(|_| "Appearance unavailable".into())
}

#[tauri::command]
pub fn appearance_save(app: tauri::AppHandle, value: Appearance) -> Result<(), String> {
    save_appearance(&appearance_path(&app)?, value)
}

#[tauri::command]
pub fn native_notify(app: tauri::AppHandle, title: String, body: String) -> Result<(), String> {
    if title.chars().count() > 80 || body.chars().count() > 300 {
        return Err("Notification invalid".into());
    }
    app.notification()
        .builder()
        .title(title)
        .body(body)
        .show()
        .map_err(|_| "Notification unavailable".into())
}
#[tauri::command]
pub fn window_maximized(window: tauri::WebviewWindow) -> Result<bool, String> {
    window
        .is_maximized()
        .map_err(|_| "Window unavailable".into())
}
#[tauri::command]
pub fn window_control(window: tauri::WebviewWindow, action: String) -> Result<(), String> {
    let result = match action.as_str() {
        "minimize" => window.minimize(),
        "maximize" => {
            if window.is_maximized().map_err(|_| "Window unavailable")? {
                window.unmaximize()
            } else {
                window.maximize()
            }
        }
        "close" => window.close(),
        "drag" => window.start_dragging(),
        _ => return Err("Window action invalid".into()),
    };
    result.map_err(|_| "Window unavailable".into())
}
fn show(app: &tauri::AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        w.show().expect("Window show failed");
        w.unminimize().expect("Window restore failed");
        w.set_focus().expect("Window focus failed");
    }
}
struct TrayPresentation {
    open: tauri::menu::MenuItem<tauri::Wry>,
    hide: tauri::menu::MenuItem<tauri::Wry>,
    quit: tauri::menu::MenuItem<tauri::Wry>,
}
#[tauri::command]
pub fn tray_text(
    app: tauri::AppHandle,
    open: String,
    hide: String,
    quit: String,
    tooltip: String,
) -> Result<(), String> {
    if [&open, &hide, &quit, &tooltip]
        .iter()
        .any(|value| value.is_empty() || value.chars().count() > 80 || value.contains(['\r', '\n']))
    {
        return Err("Tray text invalid".into());
    }
    let presentation = app
        .try_state::<TrayPresentation>()
        .ok_or("Tray unavailable")?;
    presentation
        .open
        .set_text(open)
        .map_err(|_| "Tray unavailable")?;
    presentation
        .hide
        .set_text(hide)
        .map_err(|_| "Tray unavailable")?;
    presentation
        .quit
        .set_text(quit)
        .map_err(|_| "Tray unavailable")?;
    app.tray_by_id("plugworldim")
        .ok_or("Tray unavailable")?
        .set_tooltip(Some(tooltip))
        .map_err(|_| "Tray unavailable".into())
}
fn valid_language(value: &str) -> bool {
    matches!(value, "en" | "zh-CN" | "ja-JP")
}
fn load_language(path: &std::path::Path) -> Result<String, String> {
    use std::io::Read;
    let file = match std::fs::File::open(path) {
        Ok(file) => file,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok("en".into()),
        Err(_) => return Err("Language unavailable".into()),
    };
    let mut value = String::new();
    file.take(6)
        .read_to_string(&mut value)
        .map_err(|_| "Language unavailable")?;
    if !valid_language(&value) {
        return Err("Language unavailable".into());
    }
    Ok(value)
}
fn save_language(path: &std::path::Path, value: &str) -> Result<(), String> {
    if !valid_language(value) {
        return Err("Language invalid".into());
    }
    std::fs::create_dir_all(path.parent().ok_or("Language unavailable")?)
        .map_err(|_| "Language unavailable")?;
    std::fs::write(path, value.as_bytes()).map_err(|_| "Language unavailable".into())
}
#[tauri::command]
pub fn language_load(app: tauri::AppHandle) -> Result<String, String> {
    load_language(
        &app.path()
            .app_data_dir()
            .map_err(|_| "Language unavailable")?
            .join("language.txt"),
    )
}
#[tauri::command]
pub fn language_save(app: tauri::AppHandle, value: String) -> Result<(), String> {
    save_language(
        &app.path()
            .app_data_dir()
            .map_err(|_| "Language unavailable")?
            .join("language.txt"),
        &value,
    )
}
struct ShortcutAvailable(bool);

#[tauri::command]
pub fn shortcut_available(app: tauri::AppHandle) -> bool {
    app.try_state::<ShortcutAvailable>()
        .is_some_and(|status| status.0)
}

fn install_shortcut(app: &tauri::App) -> Result<(), Box<dyn std::error::Error>> {
    // Register the plugin here so a busy shortcut or an unavailable native
    // hotkey manager cannot abort startup before the workspace is usable.
    let plugin = tauri_plugin_global_shortcut::Builder::new()
        .with_shortcut("Ctrl+Shift+Space")?
        .with_handler(|app, _, event| {
            if event.state == ShortcutState::Pressed {
                show(app);
            }
        })
        .build();
    app.handle().plugin(plugin)?;
    Ok(())
}

fn install_tray(app: &tauri::App) -> Result<(), Box<dyn std::error::Error>> {
    let open = tauri::menu::MenuItem::with_id(app, "open", "Open PlugWorldIM", true, None::<&str>)?;
    let hide = tauri::menu::MenuItem::with_id(app, "hide", "Hide window", true, None::<&str>)?;
    let quit = tauri::menu::MenuItem::with_id(app, "quit", "Quit PlugWorldIM", true, None::<&str>)?;
    let menu = tauri::menu::Menu::with_items(app, &[&open, &hide, &quit])?;
    let icon = app
        .default_window_icon()
        .ok_or("Application icon unavailable")?
        .clone();
    tauri::tray::TrayIconBuilder::with_id("plugworldim")
        .icon(icon)
        .tooltip("PlugWorldIM · Your workspace")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_tray_icon_event(|tray, event| {
            if matches!(
                event,
                tauri::tray::TrayIconEvent::Click {
                    button: tauri::tray::MouseButton::Left,
                    button_state: tauri::tray::MouseButtonState::Up,
                    ..
                }
            ) {
                show(tray.app_handle());
            }
        })
        .on_menu_event(|app, event| match event.id.as_ref() {
            "open" => show(app),
            "hide" => {
                if let Some(w) = app.get_webview_window("main") {
                    w.hide().expect("Window hide failed");
                }
            }
            "quit" => app.exit(0),
            _ => {}
        })
        .build(app)?;
    app.manage(TrayPresentation { open, hide, quit });
    Ok(())
}

pub fn setup(app: &mut tauri::App) -> Result<(), Box<dyn std::error::Error>> {
    let shortcut = install_shortcut(app).is_ok();
    app.manage(ShortcutAvailable(shortcut));
    if install_tray(app).is_err() {
        eprintln!("Tray unavailable. Closing the window will exit PlugWorldIM.");
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn transport_rejects_untrusted_destinations_and_credential_queries() {
        assert!(service_url("https://localhost:8443/v1/users/search?username=probe").is_ok());
        for url in [
            "http://localhost:8443/v1/auth/login",
            "https://localhost:9443/v1/users/me",
            "https://other.invalid:8443/v1/users/me",
            "https://user@localhost:8443/v1/users/me",
            "https://localhost:8443/v1/../admin",
            "https://localhost:8443/v1/users/me#data",
            "https://localhost:8443/v1/users/me?%61ccessToken=example",
        ] {
            assert!(service_url(url).is_err());
        }
        assert!(entry("https://other.invalid/current").is_err());
    }

    #[test]
    fn appearance_and_language_use_separate_bounded_files() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("appearance.json");
        let lang = dir.path().join("language.txt");
        assert_eq!(load_appearance(&path).unwrap(), ("cold".into(), 16, 1.0));
        assert_eq!(load_language(&lang).unwrap(), "en");
        let value = ("warm".into(), 22, 1.2);
        save_appearance(&path, value.clone()).unwrap();
        assert!(save_appearance(&path, ("cold".into(), 23, 1.0)).is_err());
        for locale in ["en", "zh-CN", "ja-JP"] {
            save_language(&lang, locale).unwrap();
            assert!(save_language(&lang, "bad").is_err());
            assert_eq!(load_language(&lang).unwrap(), locale);
            assert_eq!(load_appearance(&path).unwrap(), value);
        }
        for bytes in [
            b"not-json".as_slice(),
            b"[\"cold\",23,1]",
            b"[\"cold\",16,2]",
            &[b'x'; 65],
        ] {
            std::fs::write(&path, bytes).unwrap();
            assert_eq!(load_appearance(&path).unwrap_err(), "Appearance invalid");
        }
        std::fs::write(&lang, [b'e'; 4096]).unwrap();
        assert_eq!(load_language(&lang).unwrap_err(), "Language unavailable");
        assert_eq!(
            load_appearance(dir.path()).unwrap_err(),
            "Appearance unavailable"
        );
    }

    #[test]
    fn windows_credential_manager_rotation_and_logout() {
        let nonce = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let slot = format!("{ORIGIN}/tests/{}/{nonce}", std::process::id());
        assert_eq!(credential_read(slot.clone()).unwrap(), None);
        struct Owned(String);
        impl Drop for Owned {
            fn drop(&mut self) {
                let _ = credential_remove(self.0.clone());
            }
        }
        let _cleanup = Owned(slot.clone());
        for value in ["first-fixture", "rotated-fixture"] {
            credential_write(slot.clone(), value.into()).unwrap();
            assert_eq!(
                credential_read(slot.clone()).unwrap().as_deref(),
                Some(value)
            );
        }
        credential_remove(slot.clone()).unwrap();
        assert_eq!(credential_read(slot).unwrap(), None);
    }
}
