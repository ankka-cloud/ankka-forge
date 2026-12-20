//! The fixed parts beside the real sidecar: a route's own path is the platform's to open, and it
//! opens it to a verified token alone. PROTECTED: part of the forge's template.
#![cfg(feature = "slow")]

mod fixtures;

use fixtures::{Note, SetNote};

#[test]
fn a_route_refuses_a_caller_with_no_token_and_serves_a_named_user() {
    let mut running = forge::testing::start(fixtures::without_topics);

    // The route's own path: refused by the platform before this process is asked.
    let nobody = running.http().get("/notes/n1").send().unwrap();
    assert_eq!(nobody.status, 401, "{}", nobody.text());
    let header_alone = running.http().get("/notes/n1").header("x-forge-stand-in", "alice").send().unwrap();
    assert_eq!(header_alone.status, 401, "{}", header_alone.text());
    let written = running.http().post("/notes/n1").json(&SetNote { text: "x".to_string() }).send().unwrap();
    assert_eq!(written.status, 401, "{}", written.text());

    // The same routes as a named user, through the path the forge's core calls.
    let set = running.as_user("alice").post("/notes/n1", &SetNote { text: "hello".to_string() });
    assert!(set.status < 300, "{}\n{}", set.text(), running.logs());
    let unnamed = running.http().get("/_forge/call/notes/n1").send().unwrap();
    assert_eq!(unnamed.status, 401, "{}", unnamed.text());

    // With and without the last slash, as a route's own path is.
    assert_eq!(running.as_user("alice").get("/notes/").text(), "many");
    assert_eq!(running.as_user("alice").get("/notes").text(), "many");
    for path in ["/notes/", "/notes"] {
        let nobody = running.http().get(path).send().unwrap();
        assert_eq!(nobody.status, 401, "{path}: {}", nobody.text());
    }

    running.restart();
    let note: Note = running.as_user("alice").get("/notes/n1").json().unwrap();
    assert_eq!(note, Note { id: "n1".to_string(), text: "hello".to_string() });

    let spec: forge::Spec = running.http().get("/_forge/spec").send().unwrap().json().unwrap();
    assert_eq!(spec.routes.len(), 6);
}
