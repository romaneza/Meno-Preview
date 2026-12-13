//! Embedded FTP server (libunftp) that cameras upload to.

use crate::library::{Library, Sink};
use async_trait::async_trait;
use libunftp::notification::{DataEvent, DataListener, EventMeta, PresenceEvent, PresenceListener};
use libunftp::options::{ActivePassiveMode, Shutdown};
use libunftp::ServerBuilder;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::oneshot;
use unftp_core::auth::{AuthenticationError, Authenticator, Credentials, Principal};
use unftp_sbe_fs::Filesystem;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct FtpConfig {
    pub port: u16,
    /// Empty username = accept any login (handy for testing).
    pub username: String,
    pub password: String,
    pub passive_start: u16,
    pub passive_end: u16,
    pub allow_active: bool,
}

impl Default for FtpConfig {
    fn default() -> Self {
        Self {
            port: 21,
            username: "camera".into(),
            password: "1234".into(),
            passive_start: 50000,
            passive_end: 50100,
            allow_active: true,
        }
    }
}

#[derive(Debug)]
struct PasswordAuth {
    username: String,
    password: String,
    sink: Arc<dyn Sink>,
}

#[async_trait]
impl Authenticator for PasswordAuth {
    async fn authenticate(&self, username: &str, creds: &Credentials) -> Result<Principal, AuthenticationError> {
        let ok = self.username.is_empty()
            || (username == self.username && creds.password.as_deref().unwrap_or("") == self.password);
        if ok {
            let ip = creds.source_ip.to_canonical();
            let local = local_ip_address::list_afinet_netifas()
                .map(|l| l.iter().any(|(_, a)| *a == ip))
                .unwrap_or(false)
                || ip.is_loopback();
            if local {
                self.sink.log(
                    "warn",
                    format!("Login dari {ip} = komputer INI sendiri (aplikasi FTP/Finder di Mac/PC ini), bukan dari kamera."),
                );
            } else {
                self.sink.log("ok", format!("Login berhasil dari {ip} (kamera)"));
            }
            Ok(Principal { username: username.to_owned() })
        } else {
            self.sink.log(
                "warn",
                format!("Login ditolak dari {} (user \"{}\"). Cek user/password di kamera.", creds.source_ip, username),
            );
            if username != self.username {
                Err(AuthenticationError::BadUser)
            } else {
                Err(AuthenticationError::BadPassword)
            }
        }
    }
}


#[derive(Debug)]
struct Uploads {
    lib: Arc<Library>,
}

#[async_trait]
impl DataListener for Uploads {
    async fn receive_data_event(&self, e: DataEvent, _m: EventMeta) {
        let (path, bytes) = match e {
            DataEvent::Put { path, bytes } => (path, Some(bytes)),
            DataEvent::Renamed { to, .. } => (to, None),
            _ => return,
        };
        if let Some(local) = self.lib.local_path(&path) {
            let lib = self.lib.clone();
            tokio::spawn(async move { lib.on_file(local, bytes).await });
        }
    }
}

#[derive(Debug)]
struct Presence {
    sink: Arc<dyn Sink>,
}

#[async_trait]
impl PresenceListener for Presence {
    async fn receive_presence_event(&self, e: PresenceEvent, m: EventMeta) {
        if m.username == "unknown" {
            return;
        }
        match e {
            PresenceEvent::LoggedIn => {
                self.sink.log("ok", format!("Kamera terhubung (user \"{}\")", m.username));
                self.sink.emit("camera", serde_json::json!({ "connected": true, "user": m.username }));
            }
            PresenceEvent::LoggedOut => {
                self.sink.log("info", format!("Kamera memutus koneksi (user \"{}\")", m.username));
                self.sink.emit("camera", serde_json::json!({ "connected": false, "user": m.username }));
            }
        }
    }
}

/// slog drain that forwards libunftp's protocol log (commands + replies) to the UI and a file,
/// so we can see exactly what a camera sends.
struct UiDrain {
    sink: std::panic::AssertUnwindSafe<Arc<dyn Sink>>,
    file: std::sync::Mutex<Option<std::fs::File>>,
}

impl slog::Drain for UiDrain {
    type Ok = ();
    type Err = slog::Never;
    fn log(&self, r: &slog::Record, values: &slog::OwnedKVList) -> Result<(), slog::Never> {
        let raw = format!("{}", r.msg());
        let mut kv = KvCollect(String::new());
        let _ = slog::KV::serialize(values, r, &mut kv);
        let _ = slog::KV::serialize(&r.kv(), r, &mut kv);
        let msg = raw
            .replace("Control channel event Command(", "→ ")
            .replace("Control channel reply CodeAndMsg { code: ", "← ")
            .replace("Control channel reply ", "← ")
            .replace("Control channel error ", "✗ ");
        let level = match r.level() {
            slog::Level::Critical | slog::Level::Error => "error",
            slog::Level::Warning => "warn",
            _ => "ftp",
        };
        let line = format!("{}{}", msg, kv.0);
        if let Ok(mut f) = self.file.lock() {
            if let Some(f) = f.as_mut() {
                use std::io::Write;
                let _ = writeln!(f, "{} [{}] {}", chrono::Local::now().format("%H:%M:%S%.3f"), r.level().as_short_str(), line);
            }
        }
        // Keep the UI readable: protocol lines + warnings, skip internal chatter.
        let show = level != "ftp"
            || (msg.starts_with('→') || msg.starts_with('←')) && !msg.starts_with("← None")
            || ["STOR", "Incoming", "passive", "closed", "Data channel"].iter().any(|k| raw.contains(k));
        if show {
            self.sink.log(level, line);
        }
        Ok(())
    }
}

struct KvCollect(String);
impl slog::Serializer for KvCollect {
    fn emit_arguments(&mut self, key: slog::Key, val: &std::fmt::Arguments) -> slog::Result {
        if matches!(key, "source" | "peer" | "client") {
            self.0.push_str(&format!(" [{}={}]", key, val));
        }
        Ok(())
    }
}

pub struct RunningServer {
    shutdown: Option<oneshot::Sender<()>>,
    pub handle: tokio::task::JoinHandle<()>,
    pub port: u16,
    pub root: PathBuf,
}

impl RunningServer {
    pub async fn stop(mut self) {
        if let Some(tx) = self.shutdown.take() {
            let _ = tx.send(());
        }
        let _ = tokio::time::timeout(Duration::from_secs(3), &mut self.handle).await;
        self.handle.abort();
    }
}

pub async fn start(cfg: &FtpConfig, lib: Arc<Library>, sink: Arc<dyn Sink>) -> Result<RunningServer, String> {
    let root = lib.root.clone();
    let listener = tokio::net::TcpListener::bind(("0.0.0.0", cfg.port)).await.map_err(|e| {
        if e.kind() == std::io::ErrorKind::AddrInUse {
            format!("Port {} sudah dipakai aplikasi lain. Ganti port di Pengaturan.", cfg.port)
        } else if e.kind() == std::io::ErrorKind::PermissionDenied {
            format!("Tidak diizinkan memakai port {}. Coba port di atas 1024, misalnya 2121.", cfg.port)
        } else {
            format!("Gagal membuka port {}: {e}", cfg.port)
        }
    })?;
    let (pstart, pend) = if cfg.passive_start <= cfg.passive_end {
        (cfg.passive_start, cfg.passive_end)
    } else {
        (cfg.passive_end, cfg.passive_start)
    };
    let (tx, rx) = oneshot::channel::<()>();
    let fs_root = root.clone();
    let auth = Arc::new(PasswordAuth {
        username: cfg.username.clone(),
        password: cfg.password.clone(),
        sink: sink.clone(),
    });
    let server = ServerBuilder::with_authenticator(
        Box::new(move || Filesystem::new(fs_root.clone()).expect("ftp root folder")),
        auth,
    )
    .greeting("MenoPreview FTP ready")
    .passive_ports(pstart..=pend)
    .active_passive_mode(if cfg.allow_active {
        ActivePassiveMode::ActiveAndPassive
    } else {
        ActivePassiveMode::PassiveOnly
    })
    .idle_session_timeout(1800)
    .logger(slog::Logger::root(
        slog::Drain::fuse(UiDrain {
            sink: std::panic::AssertUnwindSafe(sink.clone()),
            file: std::sync::Mutex::new(
                std::fs::OpenOptions::new().create(true).append(true).open(root.join("menopreview-ftp-log.txt")).ok(),
            ),
        }),
        slog::o!(),
    ))
    .notify_data(Uploads { lib: lib.clone() })
    .notify_presence(Presence { sink: sink.clone() })
    .shutdown_indicator(async move {
        let _ = rx.await;
        Shutdown::new().grace_period(Duration::from_secs(1))
    })
    .build()
    .map_err(|e| format!("Konfigurasi FTP tidak valid: {e}"))?;

    let sink2 = sink.clone();
    let handle = tokio::spawn(async move {
        if let Err(e) = server.listen_with_listener(listener).await {
            sink2.log("error", format!("Server FTP berhenti: {e}"));
        }
    });
    Ok(RunningServer { shutdown: Some(tx), handle, port: cfg.port, root })
}
