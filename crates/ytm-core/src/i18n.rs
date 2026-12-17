//! Localization hook for user-facing messages originating in `ytm-core`.
//!
//! Headless consumers (such as mobile/FFI) receive American English fallback text
//! without pulling in `fluent-templates` or bundled locale files. The desktop app
//! registers its Fluent translator at startup via [`set_translator`].

use std::sync::OnceLock;

/// A typed argument passed to a localized message.
#[derive(Clone, Debug)]
pub enum Arg<'a> {
    Str(&'a str),
    Num(u64),
}

/// Converts a `tr!` argument value into [`Arg`].
pub trait AsArg {
    fn as_arg(&self) -> Arg<'_>;
}

impl AsArg for str {
    fn as_arg(&self) -> Arg<'_> {
        Arg::Str(self)
    }
}

impl AsArg for &str {
    fn as_arg(&self) -> Arg<'_> {
        Arg::Str(self)
    }
}

impl AsArg for String {
    fn as_arg(&self) -> Arg<'_> {
        Arg::Str(self.as_str())
    }
}

impl AsArg for &String {
    fn as_arg(&self) -> Arg<'_> {
        Arg::Str(self.as_str())
    }
}

impl AsArg for u64 {
    fn as_arg(&self) -> Arg<'_> {
        Arg::Num(*self)
    }
}

pub fn arg<T: AsArg + ?Sized>(v: &T) -> Arg<'_> {
    v.as_arg()
}

type TextFn = fn(&'static str) -> &'static str;
type FormatFn = fn(&'static str, &[(&'static str, Arg<'_>)]) -> String;

static TRANSLATOR: OnceLock<(TextFn, FormatFn)> = OnceLock::new();

/// Register a custom translator (called by desktop's Fluent i18n at startup).
/// Only the first call takes effect.
pub fn set_translator(text: TextFn, format: FormatFn) {
    let _ = TRANSLATOR.set((text, format));
}

/// Look up a static message by its Fluent id.
pub fn text(id: &'static str) -> &'static str {
    if let Some((f, _)) = TRANSLATOR.get() {
        return f(id);
    }
    fallback_text(id)
}

/// Look up a message with variables by its Fluent id.
pub fn format(id: &'static str, args: &[(&'static str, Arg<'_>)]) -> String {
    if let Some((_, f)) = TRANSLATOR.get() {
        return f(id, args);
    }
    fallback_format(id, args)
}

fn fallback_text(id: &'static str) -> &'static str {
    match id {
        "backend-stream-refused" => "YouTube refused each stream it had for this song lately; try again later",
        "backend-proxy-region" => "YouTube Music isn't available where your proxy connects from. Try another proxy or server (Settings › Network)",
        "backend-region" => "YouTube Music isn't available in the country this connection comes from",
        "backend-bot-check" => "Google is asking this connection to prove it isn't a bot, so YouTube Music won't answer the app for now. Try again later or from another network",
        "backend-signed-out" => "YouTube Music signed this session out; sign in again",
        "backend-cookie-no-sapisid" => "these cookies have no SAPISID cookie, so they aren't from a signed-in session; sign in again",
        "backend-channel-account-changed" => "The account changed meanwhile; pick the channel again",
        "backend-channel-not-saved" => "Couldn't save the channel choice",
        "player-lyrics-original-retimed" => "Timed from the original",
        "lyrics-source-local-file" => "Local file",
        "nav-from-library" => "From your library",
        "settings-custom" => "Custom",
        "settings-proxy-use-system" => "Use Windows settings",
        "settings-proxy-use-system-system" => "Use system settings",
        "settings-proxy-off" => "No proxy",
        "settings-proxy-not-an-address" => "that isn't a proxy address, like http://127.0.0.1:8080",
        "settings-proxy-scheme" => "use an http:// or socks5:// address",
        "settings-proxy-no-host" => "the address needs a host",
        "settings-proxy-no-port" => "the address needs a port, like :8080",
        "settings-proxy-timed-out" => "the proxy didn't answer in time.",
        "settings-proxy-sign-in-refused" => "the proxy didn't accept the username or password.",
        "settings-proxy-not-found" => "couldn't find that proxy's address.",
        "jam-connection-lost" => "Lost the connection to the jam",
        "jam-not-found" => "No jam with that code. Check it and try again",
        "jam-code-taken" => "That jam code is taken, try again",
        "jam-full" => "That jam is full",
        "jam-host-only-playback" => "Only the host can control playback",
        "jam-adding-off" => "The host turned off adding songs",
        "jam-host-only" => "Only the host can do that",
        "jam-slow-down" => "Slow down a little",
        "jam-host-ended" => "The host ended the jam",
        _ => id,
    }
}

fn fallback_format(id: &'static str, args: &[(&'static str, Arg<'_>)]) -> String {
    let str_arg = |name: &str| {
        args.iter().find_map(|(k, v)| {
            (*k == name).then(|| match v {
                Arg::Str(s) => (*s).to_owned(),
                Arg::Num(n) => n.to_string(),
            })
        })
    };
    let num_arg = |name: &str| {
        args.iter().find_map(|(k, v)| match v {
            Arg::Num(n) if *k == name => Some(*n),
            _ => None,
        })
    };
    match id {
        "backend-http-status" => format!("YouTube Music returned HTTP {}", str_arg("status").unwrap_or_default()),
        "backend-http-status-message" => {
            format!("YouTube Music returned HTTP {}: {}", str_arg("status").unwrap_or_default(), str_arg("message").unwrap_or_default())
        }
        "settings-proxy-not-answering" => format!("nothing is answering at {}. Is the proxy running?", str_arg("address").unwrap_or_default()),
        "status-songs" => {
            let n = num_arg("count").unwrap_or(0);
            if n == 1 { format!("{n} song") } else { format!("{n} songs") }
        }
        "status-episodes" => {
            let n = num_arg("count").unwrap_or(0);
            if n == 1 { format!("{n} episode") } else { format!("{n} episodes") }
        }
        _ => id.to_owned(),
    }
}

/// Core-internal translation macro matching desktop's `tr!` syntax.
#[macro_export]
macro_rules! tr {
    ($id:literal) => {
        $crate::i18n::text($id)
    };
    ($id:literal, $($name:ident = $value:expr),+ $(,)?) => {
        $crate::i18n::format($id, &[$((stringify!($name), $crate::i18n::arg(&$value))),+])
    };
}
