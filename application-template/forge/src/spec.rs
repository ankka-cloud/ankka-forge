//! What a version offers. PROTECTED: part of the forge's template; the agent cannot change it.
//!
//! `GET /_forge/spec` answers it to the forge's core, which uses it to probe every route, to
//! confirm that the routes are the operations of the purpose, and to learn which topics the
//! proving copy uses.

use std::cell::RefCell;

use ankka::proto;
use ankka::serde::{Deserialize, Serialize};

/// One route of the application, at its own path.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct SpecRoute {
    pub method: String,
    pub path: String,
    pub streaming: bool,
    pub changes: bool,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq, Eq)]
pub struct SpecComponent {
    pub id: String,
    pub kind: String,
}

#[derive(Serialize, Deserialize, Clone, Debug, Default, PartialEq, Eq)]
pub struct SpecTopics {
    pub consumes: Vec<String>,
    pub produces: Vec<String>,
}

#[derive(Serialize, Deserialize, Clone, Debug, Default, PartialEq, Eq)]
pub struct Spec {
    pub template: String,
    pub sdk: String,
    pub routes: Vec<SpecRoute>,
    pub components: Vec<SpecComponent>,
    pub topics: SpecTopics,
}

thread_local! {
    /// What the service this thread built offers.
    static CURRENT: RefCell<Spec> = RefCell::new(Spec::default());
}

pub(crate) fn set(spec: Spec) {
    CURRENT.set(spec);
}

pub(crate) fn current() -> Spec {
    CURRENT.with_borrow(Spec::clone)
}

fn kind(component: &proto::Component) -> &'static str {
    match proto::Kind::try_from(component.kind) {
        Ok(proto::Kind::EventSourcedEntity) => "event-sourced-entity",
        Ok(proto::Kind::KeyValueEntity) => "key-value-entity",
        Ok(proto::Kind::Workflow) => "workflow",
        Ok(proto::Kind::View) => "view",
        Ok(proto::Kind::Consumer) => "consumer",
        Ok(proto::Kind::TimedAction) => "timed-action",
        Ok(proto::Kind::Agent) => "agent",
        Ok(proto::Kind::AutonomousAgent) => "autonomous-agent",
        Err(_) => "unknown",
    }
}

fn topic_of(source: &proto::Source) -> Option<String> {
    match &source.source {
        Some(proto::source::Source::Topic(name)) => Some(name.clone()),
        _ => None,
    }
}

/// The topics a component reads and the topics it publishes to.
pub(crate) fn topics_of(component: &proto::Component) -> (Vec<String>, Vec<String>) {
    match &component.detail {
        Some(proto::component::Detail::View(view)) => (
            view.source
                .iter()
                .chain(&view.sources)
                .filter_map(topic_of)
                .collect(),
            Vec::new(),
        ),
        Some(proto::component::Detail::Consumer(consumer)) => {
            let mut produces: Vec<String> = consumer
                .produces
                .iter()
                .map(|publication| publication.topic.clone())
                .chain(consumer.produces_to.clone())
                .collect();
            produces.dedup();
            (
                consumer.source.iter().filter_map(topic_of).collect(),
                produces,
            )
        }
        _ => (Vec::new(), Vec::new()),
    }
}

/// Every route, every component and every topic of the application.
pub(crate) fn describe(discovered: &proto::Spec, routes: Vec<SpecRoute>) -> Spec {
    let mut topics = SpecTopics::default();
    for component in &discovered.components {
        let (consumes, produces) = topics_of(component);
        topics.consumes.extend(consumes);
        topics.produces.extend(produces);
    }
    Spec {
        template: crate::TEMPLATE_VERSION.to_string(),
        sdk: discovered
            .sdk
            .as_ref()
            .map(|sdk| sdk.version.clone())
            .unwrap_or_default(),
        routes,
        components: discovered
            .components
            .iter()
            .filter(|c| !c.id.starts_with("ankka-"))
            .map(|c| SpecComponent {
                id: c.id.clone(),
                kind: kind(c).to_string(),
            })
            .collect(),
        topics,
    }
}
