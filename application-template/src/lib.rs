//! The application. This file is the agent's: it declares the application's modules and registers
//! every component and every API. Nothing is found by scanning, so what is not registered here is
//! not part of the service.

pub fn components(app: forge::App) -> forge::App {
    app
}
