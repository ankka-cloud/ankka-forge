//! The access check's own tests: the decision, row for row. PROTECTED: part of the forge's template.

use std::collections::BTreeMap;

use ankka::prelude::*;
use forge::access::{Door, Env, Mode, RouteFacts, USERS, decide};
use forge::{Kind, Who};

const READ: RouteFacts = RouteFacts { method: "GET", changes: false };
const READ_THAT_CHANGES: RouteFacts = RouteFacts { method: "GET", changes: true };
const WRITE: RouteFacts = RouteFacts { method: "POST", changes: true };

fn env(mode: Mode) -> Env {
    Env {
        mode,
        project: "shop".to_string(),
        core: "forge".to_string(),
        role: "application-user".to_string(),
    }
}

fn principal(roles: &[&str]) -> Principal {
    Principal {
        subject: "u-1".to_string(),
        name: Some("Alice".to_string()),
        email: None,
        email_verified: false,
        roles: roles.iter().map(|r| (*r).to_string()).collect(),
        claims: BTreeMap::new(),
        issuer: Some(USERS.to_string()),
        acting: None,
    }
}

fn core() -> Caller {
    Caller::Service {
        project: "shop".to_string(),
        name: "forge".to_string(),
    }
}

fn status(decision: Result<Who, HttpProblem>) -> u16 {
    match decision {
        Ok(who) => panic!("admitted as {who:?}"),
        Err(problem) => problem.status,
    }
}

#[test]
fn a_person_with_the_role_is_admitted_to_the_running_application() {
    let user = principal(&["application-user"]);
    let who = decide(Door::Person, &Caller::Gateway, Some(&user), None, WRITE, &env(Mode::Running)).unwrap();
    assert_eq!(
        who,
        Who {
            subject: "u-1".to_string(),
            name: Some("Alice".to_string()),
            kind: Kind::Person
        }
    );
}

#[test]
fn a_person_is_named_by_their_username_when_the_token_has_no_name() {
    let mut user = principal(&["application-user"]);
    user.name = None;
    user.claims.insert("preferred_username".to_string(), "alice".to_string());
    let who = decide(Door::Person, &Caller::Gateway, Some(&user), None, READ, &env(Mode::Running)).unwrap();
    assert_eq!(who.name.as_deref(), Some("alice"));
}

#[test]
fn a_person_without_the_role_is_forbidden() {
    let user = principal(&["someone-else"]);
    assert_eq!(status(decide(Door::Person, &Caller::Gateway, Some(&user), None, READ, &env(Mode::Running))), 403);
}

#[test]
fn no_role_configured_admits_nobody() {
    let user = principal(&[""]);
    let mut running = env(Mode::Running);
    running.role = String::new();
    assert_eq!(status(decide(Door::Person, &Caller::Gateway, Some(&user), None, READ, &running)), 403);
}

#[test]
fn a_request_with_no_verified_identity_is_unauthenticated() {
    assert_eq!(status(decide(Door::Person, &Caller::Gateway, None, None, READ, &env(Mode::Running))), 401);
}

#[test]
fn a_token_from_another_issuer_is_forbidden() {
    let mut user = principal(&["application-user"]);
    user.issuer = Some("staff".to_string());
    assert_eq!(status(decide(Door::Person, &Caller::Gateway, Some(&user), None, READ, &env(Mode::Running))), 403);
}

#[test]
fn the_proving_copy_is_not_for_people() {
    let user = principal(&["application-user"]);
    assert_eq!(status(decide(Door::Person, &Caller::Gateway, Some(&user), None, READ, &env(Mode::Proving))), 403);
}

#[test]
fn a_token_is_honoured_from_the_gateway_alone() {
    let user = principal(&["application-user"]);
    let running = env(Mode::Running);
    assert_eq!(status(decide(Door::Person, &core(), Some(&user), None, READ, &running)), 403);
    assert_eq!(status(decide(Door::Person, &Caller::Local, Some(&user), None, READ, &running)), 403);
    assert_eq!(status(decide(Door::Person, &Caller::Local, Some(&user), None, READ, &env(Mode::Local))), 403);
}

#[test]
fn the_core_reads_on_either_deployment_and_changes_nothing() {
    for mode in [Mode::Running, Mode::Proving] {
        let who = decide(Door::Forge, &core(), None, None, READ, &env(mode)).unwrap();
        assert_eq!(who.kind, Kind::Core);
        assert_eq!(status(decide(Door::Forge, &core(), None, None, READ_THAT_CHANGES, &env(mode))), 403);
        assert_eq!(status(decide(Door::Forge, &core(), None, None, WRITE, &env(mode))), 403);
    }
}

#[test]
fn a_stand_in_user_is_honoured_by_the_proving_copy_alone() {
    let who = decide(Door::Forge, &core(), None, Some("alice"), WRITE, &env(Mode::Proving)).unwrap();
    assert_eq!(
        who,
        Who {
            subject: "stand-in:alice".to_string(),
            name: Some("alice".to_string()),
            kind: Kind::StandIn
        }
    );
    assert_eq!(status(decide(Door::Forge, &core(), None, Some("alice"), WRITE, &env(Mode::Running))), 403);
    assert_eq!(status(decide(Door::Forge, &core(), None, Some("alice"), READ, &env(Mode::Running))), 403);
}

#[test]
fn a_stand_in_users_name_is_a_plain_word() {
    let proving = env(Mode::Proving);
    assert_eq!(status(decide(Door::Forge, &core(), None, Some("a b"), READ, &proving)), 403);
    assert_eq!(status(decide(Door::Forge, &core(), None, Some(""), READ, &proving)), 403);
    assert_eq!(status(decide(Door::Forge, &core(), None, Some(&"x".repeat(65)), READ, &proving)), 403);
}

#[test]
fn only_the_core_is_the_core() {
    let proving = env(Mode::Proving);
    let another = Caller::Service {
        project: "shop".to_string(),
        name: "orders".to_string(),
    };
    let elsewhere = Caller::Service {
        project: "other".to_string(),
        name: "forge".to_string(),
    };
    let machine = Caller::Machine {
        organization: "acme".to_string(),
        name: "forge".to_string(),
    };
    for caller in [another, elsewhere, machine, Caller::Gateway, Caller::Local] {
        assert_eq!(status(decide(Door::Forge, &caller, None, Some("alice"), READ, &proving)), 403, "{caller:?}");
    }
}

#[test]
fn locally_a_header_names_the_caller() {
    let local = env(Mode::Local);
    let who = decide(Door::Forge, &Caller::Local, None, Some("alice"), WRITE, &local).unwrap();
    assert_eq!(who.kind, Kind::StandIn);
    assert_eq!(status(decide(Door::Forge, &Caller::Local, None, None, READ, &local)), 401);
    // The core is not a local caller, and a deployed service has no local mode.
    assert_eq!(status(decide(Door::Forge, &Caller::Local, None, Some("alice"), READ, &env(Mode::Running))), 403);
}

#[test]
fn a_mode_is_running_or_proving_and_nothing_else() {
    assert_eq!(Mode::parse("running"), Some(Mode::Running));
    assert_eq!(Mode::parse("proving"), Some(Mode::Proving));
    assert_eq!(Mode::parse("local"), None);
    assert_eq!(Mode::parse(""), None);
}
