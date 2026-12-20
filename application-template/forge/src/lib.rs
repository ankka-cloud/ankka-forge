//! The forge's fixed parts of the application. PROTECTED: part of the forge's template; the agent
//! cannot change anything in this crate.
//!
//! The application is the agent's: `src/lib.rs` and what it declares. This crate is what the
//! application is built around, and the only way its components reach the platform:
//!
//! - [`App`], which `components` in `src/lib.rs` registers everything on;
//! - [`Api`] and [`Routes`], the only way to declare a route, which put every route behind the
//!   access check, and [`who`], which says who is calling;
//! - [`topic`], which names a topic for this deployment;
//! - [`problems`], the guard a test in `src/main.rs` runs on every commit;
//! - [`testing`], which the application's tests call it through.

pub mod access;
mod api;
mod guard;
mod spec;
pub mod testing;
mod topics;

pub use access::{Kind, Who, who};
pub use api::{Api, App, ForgeEndpoint, Person, Routes};
pub use spec::{Spec, SpecComponent, SpecRoute, SpecTopics};
pub use topics::topic;

use ankka::Service;

/// Which version of the forge's template this is. The forge reads it from `/_forge/spec`.
pub const TEMPLATE_VERSION: &str = "2";

/// The service: the application's components and APIs, then the forge's own endpoint.
///
/// # Panics
///
/// When the application breaks one of the forge's rules, naming each one. The process then exits
/// before it serves anything.
pub fn build(components: fn(App) -> App) -> Service {
    let (service, problems) = api::assemble(components);
    assert!(
        problems.is_empty(),
        "the application breaks the forge's rules:\n{}",
        problems.join("\n")
    );
    service
}

/// Every way the application breaks the forge's rules, naming the API or the component.
pub fn problems(components: fn(App) -> App) -> Vec<String> {
    api::assemble(components).1
}

/// What this version offers, as `/_forge/spec` answers it.
pub fn describe(components: fn(App) -> App) -> Spec {
    let _ = api::assemble(components);
    spec::current()
}

/// Runs the process. Refuses to start in a cluster that has not said which deployment this is,
/// so that the local mode, where a header names the caller, cannot be reached on a deployed service.
pub fn run(components: fn(App) -> App) {
    let mode = std::env::var("FORGE_MODE").ok();
    if let Some(mode) = mode.as_deref()
        && access::Mode::parse(mode).is_none()
    {
        eprintln!("refusing to start: FORGE_MODE is '{mode}', which is neither running nor proving");
        std::process::exit(1);
    }
    if mode.is_none() && std::env::var_os("KUBERNETES_SERVICE_HOST").is_some() {
        eprintln!("refusing to start: FORGE_MODE is not set, and this is a cluster");
        std::process::exit(1);
    }
    let build = move || build(components);
    // On Linux a sidecar in a container cannot reach this machine's loopback. Only locally.
    match std::env::var("FORGE_LISTEN").ok().as_deref() {
        Some("0.0.0.0") if mode.is_none() => ankka::process::run_on("0.0.0.0", build),
        _ => ankka::process::run(build),
    }
}
