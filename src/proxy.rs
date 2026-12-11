//! Re-exports headless proxy handling from `ytm-core` plus desktop webview & Windows registry helpers.

pub use ytm_core::proxy::*;

/// Read the setting once at launch, wiring Windows' Registry reader first when on Windows.
pub fn init(data_dir: &std::path::Path) {
    #[cfg(windows)]
    ytm_core::proxy::set_windows_proxy_provider(windows_proxy);
    ytm_core::proxy::init(data_dir);
}

/// A sign-in window's webview. WebView2 follows Windows' proxy by itself, so only a
/// custom proxy, or none at all, needs saying. (Chromium takes no password here: an
/// authenticated proxy asks for it in the window.) WebKitGTK goes by the desktop's
/// proxy settings, which outside GNOME and KDE are usually none: it's told whichever
/// proxy is in effect. `unbound`: no device-bound sessions (see `login::run`).
pub fn webview(b: wry::WebViewBuilder<'_>, unbound: bool) -> wry::WebViewBuilder<'_> {
    #[cfg(windows)]
    {
        use wry::WebViewBuilderExtWindows;
        // wry's own defaults, which these arguments replace.
        const DEFAULT: &str = "--disable-features=msWebOOUI,msPdfOOUI,msSmartScreenProtection";
        let features = if unbound { format!("{DEFAULT},DeviceBoundSessions,EnableBoundSessionCredentials") } else { DEFAULT.to_owned() };
        match (active(), active().resolve()) {
            (Setting::Off, _) => return b.with_additional_browser_args(format!("{features} --no-proxy-server")),
            (Setting::Custom(_), Some(p)) => {
                let scheme = if p.scheme().starts_with("socks") { "socks5" } else { p.scheme() };
                let (host, port) = (p.host_str().unwrap_or_default(), p.port_or_known_default().unwrap_or(8080));
                return b.with_additional_browser_args(format!("{features} --proxy-server={scheme}://{host}:{port}"));
            }
            _ if unbound => return b.with_additional_browser_args(features),
            _ => {}
        }
    }
    #[cfg(not(windows))]
    let _ = unbound;
    #[cfg(target_os = "linux")]
    if let Some(p) = webkit_proxy() {
        let endpoint = wry::ProxyEndpoint { host: p.host_str().unwrap_or_default().to_owned(), port: p.port_or_known_default().unwrap_or(8080).to_string() };
        return b.with_proxy_config(if p.scheme().starts_with("socks") { wry::ProxyConfig::Socks5(endpoint) } else { wry::ProxyConfig::Http(endpoint) });
    }
    b
}

#[cfg(windows)]
fn windows_proxy() -> Option<(bool, String)> {
    use windows::Win32::System::Registry::{HKEY_CURRENT_USER, RRF_RT_REG_DWORD, RRF_RT_REG_SZ, RegGetValueW};
    use windows::core::w;
    let key = w!(r"Software\Microsoft\Windows\CurrentVersion\Internet Settings");
    // SAFETY: out-buffers sized to what we pass; the strings are static.
    unsafe {
        let mut enabled = 0u32;
        let mut size = 4u32;
        let ok = RegGetValueW(HKEY_CURRENT_USER, key, w!("ProxyEnable"), RRF_RT_REG_DWORD, None, Some(&mut enabled as *mut u32 as *mut _), Some(&mut size));
        if ok.is_err() {
            return Some((false, String::new()));
        }
        let mut buf = [0u16; 1024];
        let mut size = (buf.len() * 2) as u32;
        let ok = RegGetValueW(HKEY_CURRENT_USER, key, w!("ProxyServer"), RRF_RT_REG_SZ, None, Some(buf.as_mut_ptr() as *mut _), Some(&mut size));
        let server = if ok.is_ok() { String::from_utf16_lossy(&buf[..(size as usize / 2).saturating_sub(1)]) } else { String::new() };
        Some((enabled != 0, server))
    }
}
