//! What the application's tests call it through. PROTECTED: part of the forge's template; the
//! agent cannot change it.
//!
//! Outside a cluster there is no identity provider, so a test names its caller, and the request
//! goes where the forge's own go: to the route under `/_forge/call`, by the same handler a person
//! reaches.
//!
//! ```ignore
//! let app = forge::testing::app(application::components);   // in memory, milliseconds
//! assert_eq!(app.as_user("alice").post("/items/widget/stock", &Receive { count: 2 }).status, 204);
//! let item: Item = app.as_user("alice").get("/items/widget").json().unwrap();
//! ```

use ankka::serde::Serialize;
use ankka::testkit::unit::TestRequest;
use ankka::testkit::{EndpointTestKit, TestResponse};

use crate::access::STAND_IN;
use crate::api::{App, CALL, FORGE_PREFIX, ForgeEndpoint};

/// A route's path as the forge's endpoint serves it. `/items` and `/items/` are one route.
fn call(path: &str) -> String {
    let path = path.strip_suffix('/').unwrap_or(path);
    format!("{FORGE_PREFIX}{CALL}{path}")
}

/// The application in memory: its routes and the components behind them, with nothing running.
pub struct Calls {
    kit: EndpointTestKit<ForgeEndpoint>,
}

/// The application in memory, built from `components` in `src/lib.rs`.
pub fn app(components: fn(App) -> App) -> Calls {
    Calls {
        kit: EndpointTestKit::<ForgeEndpoint>::with_service(crate::build(components)),
    }
}

impl Calls {
    /// Requests as the user `name`.
    pub fn as_user<'a>(&'a self, name: &'a str) -> As<'a> {
        As {
            kit: &self.kit,
            name: Some(name),
        }
    }

    /// Requests that name no caller, which every route refuses.
    pub fn as_nobody(&self) -> As<'_> {
        As {
            kit: &self.kit,
            name: None,
        }
    }
}

/// Requests from one caller.
pub struct As<'a> {
    kit: &'a EndpointTestKit<ForgeEndpoint>,
    name: Option<&'a str>,
}

impl<'a> As<'a> {
    /// A request to build on: `.request("GET", "/items/").query("above", "2").send()`.
    pub fn request(&self, method: &str, path: &str) -> TestRequest<'a, ForgeEndpoint> {
        let request = self.kit.request(method, &call(path));
        match self.name {
            Some(name) => request.header(STAND_IN, name),
            None => request,
        }
    }

    /// `GET path`.
    pub fn get(&self, path: &str) -> TestResponse {
        self.request("GET", path).send()
    }

    /// `DELETE path`.
    pub fn delete(&self, path: &str) -> TestResponse {
        self.request("DELETE", path).send()
    }

    /// `POST path` with `body` as JSON.
    pub fn post<B: Serialize>(&self, path: &str, body: &B) -> TestResponse {
        self.request("POST", path).json(body).send()
    }

    /// `PUT path` with `body` as JSON.
    pub fn put<B: Serialize>(&self, path: &str, body: &B) -> TestResponse {
        self.request("PUT", path).json(body).send()
    }

    /// `PATCH path` with `body` as JSON.
    pub fn patch<B: Serialize>(&self, path: &str, body: &B) -> TestResponse {
        self.request("PATCH", path).json(body).send()
    }
}

#[cfg(feature = "testkit")]
pub use beside::{AsRunning, Running, start};

#[cfg(feature = "testkit")]
mod beside {
    use ankka::serde::Serialize;
    use ankka::testkit::{AnkkaTestKit, Http, Process, TestResponse};

    use super::call;
    use crate::access::{STAND_IN, USERS};
    use crate::api::App;

    /// The application beside the real sidecar: this process, Postgres and the sidecar in Docker.
    pub struct Running {
        kit: AnkkaTestKit,
    }

    /// Starts the application beside the real sidecar. Seconds, not milliseconds.
    ///
    /// # Panics
    ///
    /// When Docker, Postgres or the sidecar does not start, saying which.
    pub fn start(components: fn(App) -> App) -> Running {
        // A route for people is open to a verified token alone, and a sidecar serving one must be
        // told whose tokens it accepts. Nothing is fetched from here: no test presents a token.
        let name = USERS.to_uppercase();
        let issuer = "https://identity.invalid/realms/local";
        let env = vec![
            ("ANKKA_AUTH_ISSUERS".to_string(), USERS.to_string()),
            (format!("ANKKA_AUTH_{name}_ISSUER"), issuer.to_string()),
            (format!("ANKKA_AUTH_{name}_JWKS_URL"), format!("{issuer}/keys")),
            (format!("ANKKA_AUTH_{name}_AUDIENCE"), "application".to_string()),
        ];
        let process = Process::of(move || crate::build(components));
        match AnkkaTestKit::start_with(process, env) {
            Ok(kit) => Running { kit },
            Err(failure) => panic!("the application did not start beside the sidecar: {failure}"),
        }
    }

    impl Running {
        /// Requests as the user `name`.
        pub fn as_user<'a>(&'a self, name: &'a str) -> AsRunning<'a> {
            AsRunning {
                http: self.kit.http(),
                name,
            }
        }

        /// The sidecar's own HTTP client, for a request that names no caller.
        pub fn http(&self) -> &Http {
            self.kit.http()
        }

        /// A new sidecar on the same database: what is still there afterwards is durable.
        pub fn restart(&mut self) {
            if let Err(failure) = self.kit.restart() {
                panic!("the sidecar did not restart: {failure}");
            }
        }

        /// The sidecar's log, for a failure's message.
        pub fn logs(&self) -> String {
            self.kit.runtime_logs()
        }
    }

    /// Requests from one user to the running application.
    pub struct AsRunning<'a> {
        http: &'a Http,
        name: &'a str,
    }

    impl AsRunning<'_> {
        fn send<B: Serialize>(&self, method: &str, path: &str, body: Option<&B>) -> TestResponse {
            let request = self
                .http
                .request(method, &call(path))
                .header(STAND_IN, self.name);
            let request = match body {
                Some(body) => request.json(body),
                None => request,
            };
            match request.send() {
                Ok(response) => response,
                Err(failure) => panic!("{method} {path} was not answered: {failure}"),
            }
        }

        /// `GET path`.
        pub fn get(&self, path: &str) -> TestResponse {
            self.send::<()>("GET", path, None)
        }

        /// `DELETE path`.
        pub fn delete(&self, path: &str) -> TestResponse {
            self.send::<()>("DELETE", path, None)
        }

        /// `POST path` with `body` as JSON.
        pub fn post<B: Serialize>(&self, path: &str, body: &B) -> TestResponse {
            self.send("POST", path, Some(body))
        }

        /// `PUT path` with `body` as JSON.
        pub fn put<B: Serialize>(&self, path: &str, body: &B) -> TestResponse {
            self.send("PUT", path, Some(body))
        }

        /// `PATCH path` with `body` as JSON.
        pub fn patch<B: Serialize>(&self, path: &str, body: &B) -> TestResponse {
            self.send("PATCH", path, Some(body))
        }
    }
}
