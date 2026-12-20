//! A small application for the forge's own tests. PROTECTED: part of the forge's template.
#![allow(dead_code)]

use ankka::effects::consumer;
use ankka::prelude::*;

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct Note {
    pub id: String,
    pub text: String,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct SetNote {
    pub text: String,
}

pub struct NoteEntity;

impl NoteEntity {
    fn set(note: &Note, request: SetNote, _: &Context) -> KeyValueEffect<Note, Done> {
        effects::update_state(Note {
            text: request.text,
            ..note.clone()
        })
        .then_reply_value(Done)
    }

    fn get(note: &Note, _: (), _: &Context) -> ReadOnlyEffect<Note> {
        effects::reply(note.clone())
    }
}

impl KeyValueEntity for NoteEntity {
    type State = Note;
    const COMPONENT_ID: &'static str = "note";

    fn empty_state(id: &str) -> Note {
        Note {
            id: id.to_string(),
            text: String::new(),
        }
    }

    fn handlers() -> KeyValueHandlers<NoteEntity> {
        KeyValueHandlers::new()
            .command("set", NoteEntity::set)
            .query("get", NoteEntity::get)
    }
}

pub struct NoteApi;

impl NoteApi {
    async fn get(request: &Request) -> Result<Note, HttpProblem> {
        Ok(request
            .client()
            .invoke(NoteEntity, request.path("id"), "get", ())
            .await?)
    }

    async fn set(request: &Request, body: SetNote) -> Result<Done, HttpProblem> {
        Ok(request
            .client()
            .invoke(NoteEntity, request.path("id"), "set", body)
            .await?)
    }

    /// Reads by its method, and changes the note.
    async fn clear(request: &Request) -> Result<Done, HttpProblem> {
        let cleared = SetNote {
            text: String::new(),
        };
        Ok(request
            .client()
            .invoke(NoteEntity, request.path("id"), "set", cleared)
            .await?)
    }

    async fn count(_: &Request) -> Result<String, HttpProblem> {
        Ok("many".to_string())
    }

    async fn caller(request: &Request) -> Result<String, HttpProblem> {
        Ok(forge::who(request).subject)
    }

    async fn watch(request: &Request, out: &mut EventSink) -> Result<(), HttpProblem> {
        out.text(request.path("id").to_string()).await;
        Ok(())
    }
}

impl forge::Api for NoteApi {
    const ID: &'static str = "NoteApi";
    const PREFIX: &'static str = "/notes";

    fn routes() -> forge::Routes<NoteApi> {
        forge::Routes::new()
            .get("/", NoteApi::count)
            .get("/{id}", NoteApi::get)
            .post("/{id}", NoteApi::set)
            .get("/{id}/clear", NoteApi::clear)
            .changes()
            .get("/{id}/caller", NoteApi::caller)
            .sse("/{id}/watch", NoteApi::watch)
    }
}

/// Reads one topic and publishes to another, both named for the deployment.
pub struct Deliveries;

impl Consumer for Deliveries {
    type Message = Note;
    const COMPONENT_ID: &'static str = "deliveries";

    fn source() -> Source {
        Source::topic(forge::topic("deliveries"))
    }

    fn start_from() -> Option<StartFrom> {
        Some(StartFrom::Earliest)
    }

    fn produces() -> Option<Publication> {
        Some(Publication::to(forge::topic("shipments")))
    }

    async fn on_message(message: Note, _: &Context) -> ConsumerEffect {
        consumer::produce(message)
    }
}

/// Names its topic as a plain string, which the guard refuses.
pub struct Plain;

impl Consumer for Plain {
    type Message = Note;
    const COMPONENT_ID: &'static str = "plain";

    fn source() -> Source {
        Source::topic("written-as-a-string")
    }

    fn start_from() -> Option<StartFrom> {
        Some(StartFrom::Earliest)
    }

    async fn on_message(_: Note, _: &Context) -> ConsumerEffect {
        consumer::done()
    }
}

/// Claims the forge's prefix, which the guard refuses.
pub struct Claims;

impl forge::Api for Claims {
    const ID: &'static str = "Claims";
    const PREFIX: &'static str = "/_forge/mine";

    fn routes() -> forge::Routes<Claims> {
        forge::Routes::new().get("/", async |_: &Request| Ok("mine".to_string()))
    }
}

pub fn components(app: forge::App) -> forge::App {
    without_topics(app).register(Deliveries)
}

/// What runs beside a sidecar that has no broker.
pub fn without_topics(app: forge::App) -> forge::App {
    app.register(NoteEntity).api(NoteApi)
}

pub fn with_a_plain_topic(app: forge::App) -> forge::App {
    components(app).register(Plain)
}

pub fn claiming_the_forges_prefix(app: forge::App) -> forge::App {
    components(app).api(Claims)
}
