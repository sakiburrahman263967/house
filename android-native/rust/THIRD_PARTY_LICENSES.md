# Third-Party Rust Crate Licenses (`mmh-downloader`)

The native Rust download engine (`android-native/rust/mmh-downloader`) links the following direct dependencies and their permissive / weak-copyleft ecosystems:

| Crate | Purpose | License |
|---|---|---|
| `tokio` | Multi-threaded async runtime & timers | MIT |
| `reqwest` | HTTP/1.1 streaming client | MIT OR Apache-2.0 |
| `rustls` | Pure-Rust TLS stack (via `reqwest/rustls-tls-webpki-roots`) | Apache-2.0 OR ISC OR MIT |
| `webpki-roots` | Mozilla CA root bundle embedded in binary | MPL-2.0 |
| `ring` | Cryptographic primitives for `rustls` | ISC / OpenSSL-style |
| `uniffi` | Kotlin <-> Rust FFI scaffolding & bindings generator | MPL-2.0 |
| `futures-util` | Async stream utilities | MIT OR Apache-2.0 |
| `bytes` | Zero-copy byte buffer slices | MIT |
| `thiserror` | Structured FFI error derive macros | MIT OR Apache-2.0 |
| `url` | RFC 3986 URL parser & host masking | MIT OR Apache-2.0 |
| `once_cell` | Safe global runtime initialization | MIT OR Apache-2.0 |
