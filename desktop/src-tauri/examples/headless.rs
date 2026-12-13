//! Headless FTP receiver for testing without the UI:
//!   cargo run --example headless -- <folder> [port]
//! Prints every event as JSON on stdout.
use menopreview_lib::{ftp, library::{Library, Sink}};
use std::sync::Arc;

struct Stdout;
impl Sink for Stdout {
    fn emit(&self, event: &str, payload: serde_json::Value) {
        println!("{event} {payload}");
    }
}

#[tokio::main]
async fn main() {
    let mut args = std::env::args().skip(1);
    let root = std::path::PathBuf::from(args.next().expect("folder"));
    let port: u16 = args.next().map(|p| p.parse().unwrap()).unwrap_or(2121);
    std::fs::create_dir_all(&root).unwrap();
    let sink: Arc<dyn Sink> = Arc::new(Stdout);
    let lib = Library::new(root, sink.clone()).unwrap();
    let cfg = ftp::FtpConfig { port, ..Default::default() };
    let srv = ftp::start(&cfg, lib, sink).await.unwrap();
    println!("listening {}", srv.port);
    tokio::signal::ctrl_c().await.ok();
    srv.stop().await;
}
