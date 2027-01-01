# Third-Party Notices

**Bloodist** is licensed under the MIT License (see [LICENSE](LICENSE)). It incorporates or links against the following open-source projects and system frameworks:

## Blood Server (`server/`)
- **Blood Standard Library & Packages** (`http`, `sql`, `sql.sqlite`, `bsqlite`, `html`, `schedule`, `tls`, `tls.io`, `verify`) — [anomalyco/blood](https://github.com/anomalyco/blood), **MIT License**.

## Windows Desktop Client (`windows/`)
- **eframe / egui** — **MIT / Apache-2.0**
- **serde / serde_json** — **MIT / Apache-2.0**
- **ureq** — **MIT / Apache-2.0**
- **chrono** — **MIT / Apache-2.0**
- **directories** — **MIT / Apache-2.0**

## Android Client (`android/`)
- **AndroidX (Core KTX, Lifecycle, Activity Compose, Jetpack Compose Material 3, Room, WorkManager)** — **Apache-2.0**
- **OkHttp & OkHttp SSE** (`com.squareup.okhttp3`) — **Apache-2.0**
- **Kotlinx Serialization & Coroutines** — **Apache-2.0**

## Linux Desktop Client (`linux/`)
- **GTK4, Libadwaita, and PyGObject** — dynamically linked system libraries provided by the host OS distribution (**LGPL-2.1+**). Not vendored or bundled in this repository.

## macOS / iOS / iPadOS Client (`apple/`)
- **SwiftUI, Foundation, Network, UserNotifications** — Apple system frameworks. Zero third-party packages.

## Fonts & Visual Assets
- **Fonts:** Uses operating-system UI font stacks only (zero external Google Fonts or bundled third-party font files).
- **Icons:** Original crimson checkmark SVG/PNG/ICO artwork created for Bloodist (MIT License).
