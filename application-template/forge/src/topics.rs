//! Topic names. PROTECTED: part of the forge's template; the agent cannot change it.
//!
//! The application is deployed twice from one image: as the running application and as the proving
//! copy the forge checks every version on. A topic name written as a plain string would be the same
//! topic on both, and the proving copy would read and publish the running application's messages.
//! So every topic name comes from [`topic`], which prefixes it on the proving copy with
//! `FORGE_TOPIC_PREFIX`.
//!
//! ```ignore
//! fn source() -> Source { Source::topic(forge::topic("deliveries")) }  // "proving.3.deliveries" on the proving copy
//! ```

use std::collections::BTreeSet;
use std::sync::Mutex;

static MADE: Mutex<BTreeSet<String>> = Mutex::new(BTreeSet::new());

pub(crate) fn prefix() -> String {
    ankka::config("FORGE_TOPIC_PREFIX").unwrap_or_default()
}

/// The name of topic `name` for this deployment.
///
/// # Panics
///
/// When `name` holds anything but letters, digits, `.`, `_` and `-`: a mistake in the source, which
/// stops the build's tests.
pub fn topic(name: &str) -> String {
    assert!(
        !name.is_empty()
            && name
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-')),
        "topic name '{name}' must be letters, digits, '.', '_' or '-'"
    );
    let full = format!("{}{name}", prefix());
    MADE.lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner)
        .insert(full.clone());
    full
}

/// Whether a name was made by [`topic`]. Used by the guard; not by the agent.
pub(crate) fn made(name: &str) -> bool {
    MADE.lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner)
        .contains(name)
}
