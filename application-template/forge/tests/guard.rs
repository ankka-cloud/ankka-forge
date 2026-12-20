//! The guard, what a version says of itself, and the routes as a test reaches them. PROTECTED:
//! part of the forge's template.

mod fixtures;

use ankka::testkit::{EndpointTestKit, with_config};
use fixtures::{Note, NoteApi, SetNote};

#[test]
fn an_application_that_keeps_the_rules_has_no_problems() {
    assert_eq!(forge::problems(fixtures::components), Vec::<String>::new());
}

#[test]
fn a_topic_named_as_a_plain_string_is_refused_naming_the_component() {
    let problems = forge::problems(fixtures::with_a_plain_topic);
    assert_eq!(problems.len(), 1, "{problems:?}");
    assert!(problems[0].contains("'plain'") && problems[0].contains("'written-as-a-string'"), "{problems:?}");
}

#[test]
fn an_api_that_claims_the_forges_prefix_is_refused_naming_it() {
    let problems = forge::problems(fixtures::claiming_the_forges_prefix);
    assert_eq!(problems.len(), 1, "{problems:?}");
    assert!(problems[0].contains("'Claims'") && problems[0].contains("/_forge"), "{problems:?}");
}

#[test]
#[should_panic(expected = "the application breaks the forge's rules")]
fn a_service_that_breaks_a_rule_is_not_built() {
    let _ = forge::build(fixtures::with_a_plain_topic);
}

#[test]
fn a_version_says_what_it_offers() {
    let spec = forge::describe(fixtures::components);
    assert_eq!(spec.template, forge::TEMPLATE_VERSION);
    assert!(!spec.sdk.is_empty());
    let routes: Vec<(&str, &str, bool, bool)> = spec
        .routes
        .iter()
        .map(|r| (r.method.as_str(), r.path.as_str(), r.streaming, r.changes))
        .collect();
    assert_eq!(
        routes,
        vec![
            ("GET", "/notes/", false, false),
            ("GET", "/notes/{id}", false, false),
            ("POST", "/notes/{id}", false, true),
            ("GET", "/notes/{id}/clear", false, true),
            ("GET", "/notes/{id}/caller", false, false),
            ("GET", "/notes/{id}/watch", true, false),
        ]
    );
    let components: Vec<(&str, &str)> = spec.components.iter().map(|c| (c.id.as_str(), c.kind.as_str())).collect();
    assert_eq!(components, vec![("deliveries", "consumer"), ("note", "key-value-entity")]);
    assert_eq!(spec.topics.consumes, vec!["deliveries"]);
    assert_eq!(spec.topics.produces, vec!["shipments"]);
}

#[test]
fn on_the_proving_copy_every_topic_carries_its_prefix() {
    with_config(&[("FORGE_TOPIC_PREFIX", "proving.3.")], || {
        assert_eq!(forge::topic("deliveries"), "proving.3.deliveries");
        assert_eq!(forge::problems(fixtures::components), Vec::<String>::new());
        let spec = forge::describe(fixtures::components);
        assert_eq!(spec.topics.consumes, vec!["proving.3.deliveries"]);
        assert_eq!(spec.topics.produces, vec!["proving.3.shipments"]);
    });
}

#[test]
#[should_panic(expected = "must be letters, digits")]
fn a_topic_name_is_a_plain_word() {
    let _ = forge::topic("two words");
}

#[test]
fn a_test_calls_a_route_as_a_named_user() {
    let app = forge::testing::app(fixtures::components);
    let alice = app.as_user("alice");
    assert_eq!(alice.post("/notes/n1", &SetNote { text: "hello".to_string() }).status, 204);
    let note: Note = alice.get("/notes/n1").json().unwrap();
    assert_eq!(note, Note { id: "n1".to_string(), text: "hello".to_string() });
    assert_eq!(alice.get("/notes/n1/caller").text(), "stand-in:alice");
    // With and without the last slash, as a route's own path is.
    assert_eq!(alice.get("/notes/").text(), "many");
    assert_eq!(alice.get("/notes").text(), "many");
    assert_eq!(alice.get("/notes/n1/clear").status, 204);
    let cleared: Note = alice.get("/notes/n1").json().unwrap();
    assert_eq!(cleared.text, "");
}

#[test]
fn a_request_that_names_no_caller_is_refused_by_every_route() {
    let app = forge::testing::app(fixtures::components);
    assert_eq!(app.as_nobody().get("/notes/n1").status, 401);
    assert_eq!(app.as_nobody().post("/notes/n1", &SetNote { text: "x".to_string() }).status, 401);
    assert_eq!(app.as_nobody().get("/notes/n1/clear").status, 401);
}

#[test]
fn a_routes_own_path_is_for_people_and_refuses_a_header() {
    let _ = forge::build(fixtures::components);
    let kit = EndpointTestKit::<forge::Person<NoteApi>>::new();
    let answered = kit.request("GET", "/notes/n1").header("x-forge-stand-in", "alice").send();
    assert_eq!(answered.status, 403);
}

#[test]
fn the_forge_reads_what_a_version_offers() {
    let _ = forge::build(fixtures::components);
    let kit = EndpointTestKit::<forge::ForgeEndpoint>::new();
    let spec: forge::Spec = kit.get("/_forge/spec").json().unwrap();
    assert_eq!(spec.routes.len(), 6);
}
