//! The application's entry point. PROTECTED: part of the forge's template; the agent cannot change it.
//!
//! It builds the service from `components` in `src/lib.rs`, which is the agent's, and adds one
//! endpoint of the forge's own, `/_forge`, which only the forge may call. `cargo run` runs this
//! file; so does the image.

fn main() {
    forge::run(application::components)
}

#[cfg(test)]
mod guard {
    /// Every route is behind the access check, no endpoint claims the forge's prefix, and every
    /// topic is named for its deployment. A commit that fails this has no image.
    #[test]
    fn the_forges_rules_hold() {
        let problems = forge::problems(application::components);
        assert!(problems.is_empty(), "{}", problems.join("\n"));
    }
}
