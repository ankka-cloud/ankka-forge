//! What the guard refuses. PROTECTED: part of the forge's template; the agent cannot change it.
//!
//! Run over what the service says of itself, in a test of `src/main.rs` on every commit and again
//! when the process starts, so a commit that breaks a rule has no image and a process that breaks
//! one serves nothing. The forge's core repeats the route check as a probe against the proving
//! copy, because a test proves what the source says and the probe proves what the service does.

use ankka::proto;

use crate::{spec, topics};

/// Every way the application breaks the forge's rules, naming the API or the component. Given
/// what the application alone declares, before the forge's own endpoint is added.
pub(crate) fn problems(discovered: &proto::Spec, prefix: &str) -> Vec<String> {
    let mut problems = Vec::new();
    // The route builder makes these impossible; the check is here so that the guarantee does not
    // rest on the builder alone.
    let authenticated = proto::endpoint::Acl::Authenticated as i32;
    for endpoint in &discovered.endpoints {
        if endpoint.acl != authenticated {
            problems.push(format!(
                "API '{}' is outside the access check: declare it with forge::Api",
                endpoint.id
            ));
        }
        for route in &endpoint.routes {
            if route.acl.is_some() {
                problems.push(format!(
                    "route '{}' of '{}' declares an access rule of its own",
                    route.id, endpoint.id
                ));
            }
        }
    }
    for endpoint in &discovered.mcp_endpoints {
        problems.push(format!(
            "'{}' is an MCP endpoint, which the access check does not cover",
            endpoint.id
        ));
    }
    for component in &discovered.components {
        let (consumes, produces) = spec::topics_of(component);
        for name in consumes.iter().chain(&produces) {
            if !topics::made(name) {
                problems.push(format!(
                    "component '{}' names topic '{name}' directly; use forge::topic(\"…\")",
                    component.id
                ));
            } else if !prefix.is_empty() && !name.starts_with(prefix) {
                problems.push(format!(
                    "component '{}' names topic '{name}' without this deployment's prefix",
                    component.id
                ));
            }
        }
    }
    problems
}
