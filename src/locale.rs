//! Re-exports content locales from `ytm-core` plus desktop localized labels.

pub use ytm_core::locale::*;

/// How a language is listed: its localized name, then its own when that differs.
pub fn language_label(l: &(&str, &str, &str)) -> String {
    let name = crate::i18n::content_language_name(l.0);
    if l.2.is_empty() || name == l.2 { name } else { format!("{name} ({})", l.2) }
}

#[cfg(test)]
mod desktop_tests {
    use super::*;

    #[test]
    fn language_labels_include_native_name_when_different() {
        assert_eq!(language_label(language("ja").unwrap()), "Japanese (日本語)");
        assert_eq!(language_label(language("en").unwrap()), "English (US)");
    }
}
