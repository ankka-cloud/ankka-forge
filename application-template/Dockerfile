# The application's process, nothing else: the platform runs the sidecar beside it in the same pod.
# One static executable, built for the musl target, so the image that runs it holds no C library and no
# shell. The compiler runs on the machine that builds and compiles for the architecture asked for, so
# neither is emulated; clang compiles what a dependency has in C.
#
# PROTECTED: part of the forge's template; the agent cannot change it.
FROM --platform=$BUILDPLATFORM rust:1.99.1-alpine AS build
RUN apk add --no-cache clang llvm
WORKDIR /src
ARG TARGETARCH
# The target for the architecture asked for, and how to compile for it when it is not this machine's.
RUN case "$TARGETARCH" in amd64) arch=x86_64 ;; arm64) arch=aarch64 ;; \
      *) echo "no Rust target is named here for $TARGETARCH" >&2; exit 1 ;; esac && \
    target="$arch-unknown-linux-musl" && rustup target add "$target" && \
    echo "export TARGET=$target" > /build-env && \
    if [ "$arch" != "$(uname -m)" ]; then echo "export TARGET_CC=clang TARGET_AR=llvm-ar \
      CARGO_TARGET_$(echo "$target" | tr a-z- A-Z_)_LINKER=rust-lld" >> /build-env; fi
# The dependencies and the forge's own crate, before the application's source is copied. They are
# fixed, so this layer is built once and every later commit starts from it.
COPY Cargo.toml Cargo.lock ./
COPY forge forge
RUN mkdir src && echo 'fn main() {}' > src/main.rs && : > src/lib.rs && \
    . /build-env && cargo build --release --locked --target "$TARGET"
# The application.
COPY src src
RUN . /build-env && touch src/main.rs src/lib.rs && \
    cargo build --release --locked --target "$TARGET" && cp "target/$TARGET/release/application" /service

FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /service /service
# The port the sidecar dials, on loopback inside the pod.
ENV ANKKA_PROCESS_PORT=9010
USER nonroot
ENTRYPOINT ["/service"]
