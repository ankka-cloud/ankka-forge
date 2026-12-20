//! The only way to declare a route. PROTECTED: part of the forge's template; the agent cannot
//! change it.
//!
//! An application's API implements [`Api`] and declares its routes with [`Routes`], whose methods
//! take the handlers the platform's own `Routes` takes. Registered with [`App::api`], each route
//! is served at its own path for people and under `/_forge/call` for the forge, by the same
//! handler, and runs only after the access check has passed. The platform's `Endpoint` is
//! implemented here and nowhere in the application, so a route outside the check cannot be
//! registered at all.

use std::cell::{Cell, RefCell};
use std::marker::PhantomData;
use std::rc::Rc;

use ankka::components::{ComponentOf, Routes as PlatformRoutes};
use ankka::effects::IntoResponse;
use ankka::prelude::*;
use ankka::proto;
use ankka::serde::de::DeserializeOwned;

use crate::access::{self, Door, Env, RouteFacts};
use crate::spec::{self, SpecRoute};
use crate::{guard, topics};

/// The forge's own prefix. No API of the application may claim it.
pub const FORGE_PREFIX: &str = "/_forge";

/// Where, under the forge's prefix, the application's routes are served to the forge.
pub const CALL: &str = "/call";

/// An API of the application: a prefix and the routes under it.
///
/// ```ignore
/// pub struct ItemApi;
///
/// impl forge::Api for ItemApi {
///     const ID: &'static str = "ItemApi";
///     const PREFIX: &'static str = "/items";
///
///     fn routes() -> forge::Routes<ItemApi> {
///         forge::Routes::new()
///             .get("/{id}", ItemApi::get)
///             .post("/{id}/stock", ItemApi::receive)
///     }
/// }
/// ```
pub trait Api: Sized + 'static {
    /// The API's id: what log lines name it by, unique within the application.
    const ID: &'static str;

    /// The path every route is under, starting with `/`: `"/items"`.
    const PREFIX: &'static str;

    /// The routes, relative to [`PREFIX`](Api::PREFIX).
    fn routes() -> Routes<Self>;
}

type AddTo<E> = Rc<dyn Fn(PlatformRoutes<E>, &str) -> PlatformRoutes<E>>;

struct Entry<A: Api> {
    method: &'static str,
    template: String,
    streaming: bool,
    changes: Rc<Cell<bool>>,
    person: AddTo<Person<A>>,
    forge: AddTo<ForgeEndpoint>,
}

/// An API's routes. Each method takes what the platform's own takes: a `get` or `delete` handler is
/// `async fn(&Request) -> Result<R, HttpProblem>`; a `post`, `put` or `patch` handler takes the
/// body as its second parameter, decoded as that parameter's type.
pub struct Routes<A: Api> {
    entries: Vec<Entry<A>>,
    problems: Vec<String>,
}

impl<A: Api> Default for Routes<A> {
    fn default() -> Routes<A> {
        Routes::new()
    }
}

/// One route added to a platform endpoint's routes: `$add` is the platform's method, `$door` the
/// path it is served on, and the handler runs only once the access check has admitted the request.
macro_rules! adder {
    ($endpoint:ty, $door:expr, $method:expr, $changes:ident, $handler:ident, |$routes:ident, $template:ident, $run:ident| $add:expr, $($arg:ident: $ty:ty),*) => {{
        let ($handler, $changes) = ($handler.clone(), $changes.clone());
        let add: AddTo<$endpoint> = Rc::new(move |$routes: PlatformRoutes<$endpoint>, $template: &str| {
            let ($handler, $changes) = ($handler.clone(), $changes.clone());
            let $run = async move |request: &Request $(, $arg: $ty)*| {
                let route = RouteFacts { method: $method, changes: $changes.get() };
                access::admit($door, request, route)?;
                $handler(request $(, $arg)*).await
            };
            $add
        });
        add
    }};
}

impl<A: Api> Routes<A> {
    /// No routes yet.
    pub fn new() -> Routes<A> {
        Routes {
            entries: Vec::new(),
            problems: Vec::new(),
        }
    }

    /// `GET template`. A route that reads; follow it with [`changes`](Routes::changes) if it does
    /// more.
    pub fn get<R, F>(self, template: &str, handler: F) -> Routes<A>
    where
        R: IntoResponse + 'static,
        F: AsyncFn(&Request) -> Result<R, HttpProblem> + 'static,
    {
        let handler = Rc::new(handler);
        let changes = Rc::new(Cell::new(false));
        let person = adder!(Person<A>, Door::Person, "GET", changes, handler, |routes, template, run| routes.get(template, run),);
        let forge = adder!(ForgeEndpoint, Door::Forge, "GET", changes, handler, |routes, template, run| routes.get(template, run),);
        self.add("GET", template, false, changes, person, forge)
    }

    /// `DELETE template`.
    pub fn delete<R, F>(self, template: &str, handler: F) -> Routes<A>
    where
        R: IntoResponse + 'static,
        F: AsyncFn(&Request) -> Result<R, HttpProblem> + 'static,
    {
        let handler = Rc::new(handler);
        let changes = Rc::new(Cell::new(true));
        let person = adder!(Person<A>, Door::Person, "DELETE", changes, handler, |routes, template, run| routes.delete(template, run),);
        let forge = adder!(ForgeEndpoint, Door::Forge, "DELETE", changes, handler, |routes, template, run| routes.delete(template, run),);
        self.add("DELETE", template, false, changes, person, forge)
    }

    /// `POST template`, the body decoded as `B` (`()` for none).
    pub fn post<B, R, F>(self, template: &str, handler: F) -> Routes<A>
    where
        B: DeserializeOwned + 'static,
        R: IntoResponse + 'static,
        F: AsyncFn(&Request, B) -> Result<R, HttpProblem> + 'static,
    {
        let handler = Rc::new(handler);
        let changes = Rc::new(Cell::new(true));
        let person = adder!(Person<A>, Door::Person, "POST", changes, handler, |routes, template, run| routes.post(template, run), body: B);
        let forge = adder!(ForgeEndpoint, Door::Forge, "POST", changes, handler, |routes, template, run| routes.post(template, run), body: B);
        self.add("POST", template, false, changes, person, forge)
    }

    /// `PUT template`, the body decoded as `B` (`()` for none).
    pub fn put<B, R, F>(self, template: &str, handler: F) -> Routes<A>
    where
        B: DeserializeOwned + 'static,
        R: IntoResponse + 'static,
        F: AsyncFn(&Request, B) -> Result<R, HttpProblem> + 'static,
    {
        let handler = Rc::new(handler);
        let changes = Rc::new(Cell::new(true));
        let person = adder!(Person<A>, Door::Person, "PUT", changes, handler, |routes, template, run| routes.put(template, run), body: B);
        let forge = adder!(ForgeEndpoint, Door::Forge, "PUT", changes, handler, |routes, template, run| routes.put(template, run), body: B);
        self.add("PUT", template, false, changes, person, forge)
    }

    /// `PATCH template`, the body decoded as `B` (`()` for none).
    pub fn patch<B, R, F>(self, template: &str, handler: F) -> Routes<A>
    where
        B: DeserializeOwned + 'static,
        R: IntoResponse + 'static,
        F: AsyncFn(&Request, B) -> Result<R, HttpProblem> + 'static,
    {
        let handler = Rc::new(handler);
        let changes = Rc::new(Cell::new(true));
        let person = adder!(Person<A>, Door::Person, "PATCH", changes, handler, |routes, template, run| routes.patch(template, run), body: B);
        let forge = adder!(ForgeEndpoint, Door::Forge, "PATCH", changes, handler, |routes, template, run| routes.patch(template, run), body: B);
        self.add("PATCH", template, false, changes, person, forge)
    }

    /// `GET template`, answered as server-sent events for as long as the handler runs.
    pub fn sse<F>(self, template: &str, handler: F) -> Routes<A>
    where
        F: AsyncFn(&Request, &mut EventSink) -> Result<(), HttpProblem> + 'static,
    {
        let handler = Rc::new(handler);
        let changes = Rc::new(Cell::new(false));
        let person = adder!(Person<A>, Door::Person, "GET", changes, handler, |routes, template, run| routes.sse(template, run), out: &mut EventSink);
        let forge = adder!(ForgeEndpoint, Door::Forge, "GET", changes, handler, |routes, template, run| routes.sse(template, run), out: &mut EventSink);
        self.add("GET", template, true, changes, person, forge)
    }

    /// Marks the route declared last as one that changes something, though its method reads. Set
    /// it for every `GET` operation the purpose marks as changing: the forge's core may call a
    /// route that only reads, and never one that changes.
    pub fn changes(mut self) -> Routes<A> {
        match self.entries.last() {
            Some(route) => route.changes.set(true),
            None => self.problems.push(format!(
                "API '{}' marks a route as changing before declaring any route",
                A::ID
            )),
        }
        self
    }

    fn add(
        mut self,
        method: &'static str,
        template: &str,
        streaming: bool,
        changes: Rc<Cell<bool>>,
        person: AddTo<Person<A>>,
        forge: AddTo<ForgeEndpoint>,
    ) -> Routes<A> {
        self.entries.push(Entry {
            method,
            template: template.to_string(),
            streaming,
            changes,
            person,
            forge,
        });
        self
    }
}

/// An API as the platform serves it to people: its own id and prefix, open to a verified token
/// alone. The application never names this type.
pub struct Person<A: Api>(PhantomData<fn() -> A>);

impl<A: Api> Endpoint for Person<A> {
    const ENDPOINT_ID: &'static str = A::ID;
    const PREFIX: &'static str = A::PREFIX;

    fn acl() -> Acl {
        Acl::Authenticated
    }

    fn routes() -> PlatformRoutes<Person<A>> {
        A::routes()
            .entries
            .iter()
            .fold(PlatformRoutes::new(), |routes, route| {
                (route.person)(routes, &route.template)
            })
    }
}

thread_local! {
    /// The application's routes as the forge's endpoint serves them, for the service this thread
    /// is building: the path under the forge's prefix, and what adds the route there.
    static CALLS: RefCell<Vec<(String, AddTo<ForgeEndpoint>)>> = const { RefCell::new(Vec::new()) };
}

/// The forge's own endpoint, open to the forge's core alone: what this version offers, and every
/// route of the application for the core to call.
pub struct ForgeEndpoint;

impl Endpoint for ForgeEndpoint {
    const ENDPOINT_ID: &'static str = "ForgeEndpoint";
    const PREFIX: &'static str = FORGE_PREFIX;

    fn acl() -> Acl {
        Acl::Callers(vec![CallerMatcher::service(Env::current().core)])
    }

    fn routes() -> PlatformRoutes<ForgeEndpoint> {
        let routes = PlatformRoutes::new().get("/spec", async |_: &Request| {
            Response::json(&spec::current())
        });
        CALLS.with_borrow(|calls| {
            calls
                .iter()
                .fold(routes, |routes, (template, add)| add(routes, template))
        })
    }
}

/// What `components` in `src/lib.rs` registers the application on.
pub struct App {
    service: Service,
    routes: Vec<SpecRoute>,
    problems: Vec<String>,
}

impl App {
    fn new() -> App {
        CALLS.with_borrow_mut(Vec::clear);
        App {
            service: Service::new("ankka-rust"),
            routes: Vec::new(),
            problems: Vec::new(),
        }
    }

    /// Registers a component by its value: an entity, a view, a consumer, a workflow, a timed
    /// action or an agent. `.register(ItemEntity)`.
    pub fn register<C: ComponentOf<M>, M>(mut self, component: C) -> App {
        self.service = self.service.register(component);
        self
    }

    /// Registers an API by its value: `.api(ItemApi)`.
    pub fn api<A: Api>(mut self, api: A) -> App {
        let _ = api;
        if A::PREFIX == FORGE_PREFIX || A::PREFIX.starts_with(&format!("{FORGE_PREFIX}/")) {
            self.problems.push(format!(
                "API '{}' claims the prefix {FORGE_PREFIX}, which is the forge's",
                A::ID
            ));
            return self;
        }
        let declared = A::routes();
        self.problems.extend(declared.problems.iter().cloned());
        for route in &declared.entries {
            let path = format!("{}{}", A::PREFIX, route.template);
            // `/items` and `/items/` are one route to the platform. Declared without the last
            // slash, which is how `testing` asks for it.
            let call = format!("{CALL}{}", path.strip_suffix('/').unwrap_or(&path));
            CALLS.with_borrow_mut(|calls| calls.push((call, route.forge.clone())));
            self.routes.push(SpecRoute {
                method: route.method.to_string(),
                path,
                streaming: route.streaming,
                changes: route.changes.get(),
            });
        }
        self.service = self.service.endpoint(Person::<A>(PhantomData));
        self
    }
}

/// The service and every way it breaks the forge's rules. Leaves what this version offers where
/// the forge's endpoint answers it from.
pub(crate) fn assemble(components: fn(App) -> App) -> (Service, Vec<String>) {
    let App {
        service,
        routes,
        mut problems,
    } = components(App::new());
    let discovered = service.discover(&proto::SidecarInfo {
        protocol_version: ankka::service::PROTOCOL_VERSION.to_string(),
        runtime_version: String::new(),
    });
    problems.extend(guard::problems(&discovered, &topics::prefix()));
    spec::set(spec::describe(&discovered, routes));
    (service.endpoint(ForgeEndpoint), problems)
}
