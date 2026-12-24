use sha2::{Digest, Sha256};
use std::io::Write;

// Only the native main WebView receives the secret. The file contains its digest,
// never a credential. Browser visits to the loopback gateway cannot claim it.
pub fn script() -> String {
    issue().unwrap_or_default()
}

fn issue() -> Option<String> {
    let home = std::path::PathBuf::from(std::env::var_os("LOCALAPPDATA")?);
    if !home.is_absolute() { return None; }
    let dir = home.join("NEXA").join("owner-boot");
    std::fs::create_dir_all(&dir).ok()?;
    let mut bytes = [0u8; 32];
    getrandom::fill(&mut bytes).ok()?;
    let proof: String = bytes.iter().map(|b| format!("{b:02x}")).collect();
    let digest = format!("{:x}", Sha256::digest(proof.as_bytes()));
    let mut file = std::fs::OpenOptions::new().write(true).create_new(true)
        .open(dir.join(format!("{digest}.once"))).ok()?;
    file.write_all(digest.as_bytes()).ok()?;
    Some(format!(r#"if (window === window.top && location.origin === '{}' &&
        location.pathname === '/' && new URLSearchParams(location.search).has('nexaBoot')) {{
        window.__nexaOwnerBoot = '{proof}';
    }}"#, crate::gateway::ORIGIN))
}
