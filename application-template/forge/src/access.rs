//! The access check. PROTECTED: part of the forge's template; the agent cannot change it.
//!
//! Every route the application declares is served twice, by the same handler:
//!
//! - at its own path, for people. The platform admits a request there only with a token the
//!   installation's identity provider signed, verified beside this process and never in it. This
//!   check then asks for the application-user role.
//! - under `/_forge/call`, for the forge. The platform admits only the forge's core there, read
//!   from the certificate of its connection. This check then decides what the core may do: read,
//!   on either deployment, and act as a stand-in user on the proving copy alone.
//!
//! [`decide`] is the whole decision, a function of what the platform established and nothing else.

use ankka::prelude::*;

/// The header that names a stand-in user: on the proving copy, from the forge; locally, from
/// anyone.
pub const STAND_IN: &str = "x-forge-stand-in";

/// The name this service gives the installation's identity provider in `ANKKA_AUTH_ISSUERS`.
pub const USERS: &str = "users";

/// Which deployment this process is.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Mode {
    /// The running application, which people use.
    Running,
    /// The proving copy, which the forge checks every version on.
    Proving,
    /// Outside a cluster: tests, and `docker compose`.
    Local,
}

impl Mode {
    /// `running` or `proving`; anything else is not a mode.
    pub fn parse(text: &str) -> Option<Mode> {
        match text {
            "running" => Some(Mode::Running),
            "proving" => Some(Mode::Proving),
            _ => None,
        }
    }
}

/// What the forge's core set in the descriptor it applied. None of it is a secret.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Env {
    pub mode: Mode,
    /// The core's project. Empty when unset, which is only outside a cluster.
    pub project: String,
    /// The core's service name.
    pub core: String,
    /// The role a person must hold to use the application.
    pub role: String,
}

impl Env {
    /// The environment this process was started with. A mode that is not one is read as
    /// `running`, the strictest; [`run`](crate::run) refuses to start with one.
    pub fn current() -> Env {
        let read = |name: &str| ankka::config(name).unwrap_or_default();
        Env {
            mode: match ankka::config("FORGE_MODE") {
                None => Mode::Local,
                Some(text) => Mode::parse(&text).unwrap_or(Mode::Running),
            },
            project: read("FORGE_PROJECT"),
            core: ankka::config("FORGE_CORE").unwrap_or_else(|| "forge".to_string()),
            role: read("FORGE_APPLICATION_ROLE"),
        }
    }
}

/// What kind of caller is calling.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    /// A person, signed in with the installation's identity provider.
    Person,
    /// A user the forge made up to check a version, or a local caller named by a header.
    StandIn,
    /// The forge's core, reading.
    Core,
}

/// The caller of a request. `subject` is stable for a person, and is what the application stores
/// when something belongs to someone.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Who {
    pub subject: String,
    pub name: Option<String>,
    pub kind: Kind,
}

/// The caller of the request a route was given. Only inside a route declared with
/// [`Routes`](crate::Routes), which has already admitted the request.
pub fn who(request: &Request) -> Who {
    match (request.principal(), request.header(STAND_IN)) {
        (Some(principal), _) => person(principal),
        (None, Some(name)) => stand_in(name.trim()),
        (None, None) => core(),
    }
}

fn person(principal: &Principal) -> Who {
    Who {
        subject: principal.subject.clone(),
        name: principal
            .name
            .clone()
            .or_else(|| principal.claims.get("preferred_username").cloned()),
        kind: Kind::Person,
    }
}

fn stand_in(name: &str) -> Who {
    Who {
        subject: format!("stand-in:{name}"),
        name: Some(name.to_string()),
        kind: Kind::StandIn,
    }
}

fn core() -> Who {
    Who {
        subject: "forge".to_string(),
        name: Some("forge".to_string()),
        kind: Kind::Core,
    }
}

/// Which of a route's two paths a request came in on.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Door {
    /// The route's own path, which the platform opens to a verified token alone.
    Person,
    /// The route under `/_forge/call`, which the platform opens to the forge's core alone.
    Forge,
}

/// What a route is, as far as the check cares.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct RouteFacts {
    pub method: &'static str,
    pub changes: bool,
}

impl RouteFacts {
    fn reads_only(self) -> bool {
        self.method == "GET" && !self.changes
    }
}

fn refuse(status: u16, message: &str) -> HttpProblem {
    HttpProblem::new(status, message)
}

fn valid_name(name: &str) -> bool {
    (1..=64).contains(&name.len())
        && name
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-'))
}

fn named(stand_in_header: Option<&str>) -> Result<Option<Who>, HttpProblem> {
    match stand_in_header.map(str::trim) {
        None => Ok(None),
        Some(name) if valid_name(name) => Ok(Some(stand_in(name))),
        Some(_) => Err(refuse(
            403,
            "a stand-in user's name is 1 to 64 letters, digits, '.', '_' or '-'",
        )),
    }
}

/// The decision, row for row as the application repository's reference page lists it. It reads the
/// caller the platform established from the connection and the identity the platform verified,
/// never a header alone, to decide which row applies.
pub fn decide(
    door: Door,
    caller: &Caller,
    principal: Option<&Principal>,
    stand_in_header: Option<&str>,
    route: RouteFacts,
    env: &Env,
) -> Result<Who, HttpProblem> {
    match door {
        Door::Person => {
            match env.mode {
                Mode::Running => {}
                Mode::Proving => return Err(refuse(403, "the proving copy is not for people")),
                Mode::Local => {
                    return Err(refuse(
                        403,
                        "locally there is no identity provider: call the route under /_forge/call, \
                         with x-forge-stand-in naming the caller",
                    ));
                }
            }
            if *caller != Caller::Gateway {
                return Err(refuse(403, "not permitted"));
            }
            let Some(principal) = principal else {
                return Err(refuse(
                    401,
                    "sign in, and send your token as 'Authorization: Bearer <token>'",
                ));
            };
            if principal.issuer.as_deref() != Some(USERS) {
                return Err(refuse(403, "not permitted"));
            }
            if principal.subject.is_empty() {
                return Err(refuse(401, "the token names nobody"));
            }
            if env.role.is_empty() || !principal.roles.contains(&env.role) {
                return Err(refuse(
                    403,
                    "you do not have the role that uses this application",
                ));
            }
            Ok(person(principal))
        }
        Door::Forge => match caller {
            Caller::Service { project, name }
                if *name == env.core && (env.project.is_empty() || *project == env.project) =>
            {
                match named(stand_in_header)? {
                    Some(who) if env.mode == Mode::Proving => Ok(who),
                    Some(_) => Err(refuse(
                        403,
                        "stand-in users are honoured by the proving copy only",
                    )),
                    None if route.reads_only() => Ok(core()),
                    None => Err(refuse(403, "the forge may only read")),
                }
            }
            Caller::Local if env.mode == Mode::Local => match named(stand_in_header)? {
                Some(who) => Ok(who),
                None => Err(refuse(401, "name the caller with x-forge-stand-in")),
            },
            _ => Err(refuse(403, "not permitted")),
        },
    }
}

/// The decision for a request, in this process's environment.
pub(crate) fn admit(door: Door, request: &Request, route: RouteFacts) -> Result<Who, HttpProblem> {
    decide(
        door,
        request.caller(),
        request.principal(),
        request.header(STAND_IN),
        route,
        &Env::current(),
    )
}
