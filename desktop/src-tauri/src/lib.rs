pub mod ftp;
pub mod library;
pub mod media;

use library::{Library, Photo, Sink};
use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::sync::Arc;
use tauri::{AppHandle, Emitter, Manager, State};
use tokio::sync::Mutex;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings {
    #[serde(flatten)]
    pub ftp: ftp::FtpConfig,
    /// Base folder where photos are saved.
    pub save_dir: String,
    /// Put each day's photos in a YYYY-MM-DD subfolder.
    pub date_subfolder: bool,
}

impl Default for Settings {
    fn default() -> Self {
        let base = dirs::picture_dir()
            .or_else(dirs::home_dir)
            .unwrap_or_else(std::env::temp_dir)
            .join("MenoPreview");
        Self {
            ftp: ftp::FtpConfig::default(),
            save_dir: base.to_string_lossy().to_string(),
            date_subfolder: true,
        }
    }
}

impl Settings {
    /// Repair invalid values (e.g. a form saved empty on an old WebView) so the server can
    /// always start: port 0 -> 21, bad passive range -> 50000-50100, relative/empty folder -> default.
    pub fn sanitized(mut self) -> Self {
        let d = Settings::default();
        if self.ftp.port == 0 {
            // Port 0 only comes from a form saved empty: treat the whole file as broken.
            return d;
        }
        if self.ftp.passive_start < 1024 || self.ftp.passive_end < 1024 {
            self.ftp.passive_start = d.ftp.passive_start;
            self.ftp.passive_end = d.ftp.passive_end;
        }
        self.ftp.username = self.ftp.username.trim().to_string();
        let dir = self.save_dir.trim().to_string();
        if dir.is_empty() || !std::path::Path::new(&dir).is_absolute() {
            self.save_dir = d.save_dir;
        } else {
            self.save_dir = dir;
        }
        self
    }
}

struct TauriSink(AppHandle);

impl Sink for TauriSink {
    fn emit(&self, event: &str, payload: serde_json::Value) {
        let _ = self.0.emit(event, payload);
    }
}

#[derive(Default)]
struct Inner {
    settings: Settings,
    server: Option<ftp::RunningServer>,
    library: Option<Arc<Library>>,
}

struct AppState(Mutex<Inner>);

#[derive(Serialize)]
struct NetIf {
    name: String,
    ip: String,
}

#[derive(Serialize)]
struct Status {
    running: bool,
    port: u16,
    root: Option<String>,
    ips: Vec<NetIf>,
}

fn settings_path(app: &AppHandle) -> Option<PathBuf> {
    app.path().app_config_dir().ok().map(|d| d.join("settings.json"))
}

fn load_settings(app: &AppHandle) -> Settings {
    settings_path(app)
        .and_then(|p| std::fs::read_to_string(p).ok())
        .and_then(|s| serde_json::from_str::<Settings>(&s).ok())
        .unwrap_or_default()
        .sanitized()
}

fn local_ips() -> Vec<NetIf> {
    let mut out = Vec::new();
    if let Ok(list) = local_ip_address::list_afinet_netifas() {
        for (name, ip) in list {
            if let std::net::IpAddr::V4(v4) = ip {
                if v4.is_loopback() || v4.is_link_local() {
                    continue;
                }
                out.push(NetIf { name, ip: v4.to_string() });
            }
        }
    }
    // Put the "primary" address first.
    if let Ok(std::net::IpAddr::V4(primary)) = local_ip_address::local_ip() {
        let p = primary.to_string();
        out.sort_by_key(|n| if n.ip == p { 0 } else { 1 });
    }
    out
}

#[tauri::command]
async fn get_settings(state: State<'_, AppState>) -> Result<Settings, String> {
    Ok(state.0.lock().await.settings.clone())
}

#[tauri::command]
async fn save_settings(app: AppHandle, state: State<'_, AppState>, settings: Settings) -> Result<(), String> {
    let settings = settings.sanitized();
    if let Some(p) = settings_path(&app) {
        if let Some(d) = p.parent() {
            let _ = std::fs::create_dir_all(d);
        }
        std::fs::write(&p, serde_json::to_string_pretty(&settings).unwrap()).map_err(|e| e.to_string())?;
    }
    state.0.lock().await.settings = settings;
    Ok(())
}

#[tauri::command]
async fn status(state: State<'_, AppState>) -> Result<Status, String> {
    let inner = state.0.lock().await;
    Ok(Status {
        running: inner.server.is_some(),
        port: inner.server.as_ref().map(|s| s.port).unwrap_or(inner.settings.ftp.port),
        root: inner.library.as_ref().map(|l| l.root.to_string_lossy().to_string()),
        ips: local_ips(),
    })
}

#[tauri::command]
async fn start_server(app: AppHandle, state: State<'_, AppState>) -> Result<Status, String> {
    let mut inner = state.0.lock().await;
    if let Some(s) = inner.server.take() {
        s.stop().await;
    }
    let settings = inner.settings.clone();
    let mut root = PathBuf::from(&settings.save_dir);
    if settings.date_subfolder {
        root.push(chrono::Local::now().format("%Y-%m-%d").to_string());
    }
    std::fs::create_dir_all(&root).map_err(|e| {
        format!(
            "Tidak bisa membuat folder {}: {e}. Pilih folder simpan lain di Pengaturan (misalnya di Pictures).",
            root.display()
        )
    })?;
    let sink: Arc<dyn Sink> = Arc::new(TauriSink(app.clone()));
    // Keep the library if the folder did not change, so the filmstrip survives a restart.
    let lib = match &inner.library {
        Some(l) if l.root == root => l.clone(),
        _ => {
            let l = Library::new(root.clone(), sink.clone()).map_err(|e| e.to_string())?;
            let l2 = l.clone();
            tokio::spawn(async move { l2.scan_existing(300).await });
            l
        }
    };
    let server = ftp::start(&settings.ftp, lib.clone(), sink.clone()).await?;
    sink.log(
        "ok",
        format!("Server FTP berjalan di port {}. Folder: {}", server.port, root.display()),
    );
    inner.server = Some(server);
    inner.library = Some(lib);
    Ok(Status {
        running: true,
        port: settings.ftp.port,
        root: Some(root.to_string_lossy().to_string()),
        ips: local_ips(),
    })
}

#[tauri::command]
async fn stop_server(app: AppHandle, state: State<'_, AppState>) -> Result<(), String> {
    let mut inner = state.0.lock().await;
    if let Some(s) = inner.server.take() {
        s.stop().await;
        TauriSink(app).log("info", "Server FTP dihentikan".into());
    }
    Ok(())
}

#[tauri::command]
async fn list_photos(state: State<'_, AppState>) -> Result<Vec<Photo>, String> {
    Ok(state.0.lock().await.library.as_ref().map(|l| l.photos()).unwrap_or_default())
}

#[tauri::command]
async fn open_folder(app: AppHandle, state: State<'_, AppState>) -> Result<(), String> {
    use tauri_plugin_opener::OpenerExt;
    let inner = state.0.lock().await;
    let dir = inner
        .library
        .as_ref()
        .map(|l| l.root.clone())
        .unwrap_or_else(|| PathBuf::from(&inner.settings.save_dir));
    let _ = std::fs::create_dir_all(&dir);
    app.opener().open_path(dir.to_string_lossy(), None::<&str>).map_err(|e| e.to_string())
}

#[tauri::command]
async fn reveal_file(app: AppHandle, path: String) -> Result<(), String> {
    use tauri_plugin_opener::OpenerExt;
    app.opener().reveal_item_in_dir(path).map_err(|e| e.to_string())
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_opener::init())
        .setup(|app| {
            let settings = load_settings(app.handle());
            app.manage(AppState(Mutex::new(Inner { settings, ..Default::default() })));
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            get_settings,
            save_settings,
            status,
            start_server,
            stop_server,
            list_photos,
            open_folder,
            reveal_file
        ])
        .run(tauri::generate_context!())
        .expect("error while running MenoPreview");
}
