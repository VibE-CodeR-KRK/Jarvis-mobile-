# Third-Party Licenses

PALM itself is licensed under the Apache License, Version 2.0 (see `LICENSE`).

## Native Runtime

| Component | Source / Coordinate | Version | License (checked in source/metadata) |
| --- | --- | --- | --- |
| llama.cpp | `third_party/llama.cpp` (`ggml-org/llama.cpp`) | `b5400` | MIT License (`third_party/llama.cpp/LICENSE`) |

## Main Android & JVM Dependencies

Checked against `gradle/libs.versions.toml`, `app/build.gradle.kts`, and Gradle artifact `.pom` metadata:

| Library | Maven Coordinate | Version | License |
| --- | --- | --- | --- |
| AndroidX Core KTX | `androidx.core:core-ktx` | `1.18.0` | Apache License 2.0 |
| AndroidX Activity Compose | `androidx.activity:activity-compose` | `1.10.1` | Apache License 2.0 |
| Jetpack Compose BOM / UI / Material 3 / Icons | `androidx.compose:compose-bom` (`ui`, `material3`, `material-icons-*`) | `2024.09.00` | Apache License 2.0 |
| AndroidX Lifecycle (`runtime-ktx`, `runtime-compose`, `viewmodel-compose`) | `androidx.lifecycle:*` | `2.8.7` | Apache License 2.0 |
| AndroidX Navigation Compose | `androidx.navigation:navigation-compose` | `2.8.9` | Apache License 2.0 |
| AndroidX Room (`room-runtime`, `room-ktx`, `room-compiler`) | `androidx.room:*` | `2.7.0` | Apache License 2.0 |
| Kotlinx Coroutines (`core`, `android`, `test`) | `org.jetbrains.kotlinx:kotlinx-coroutines-*` | `1.10.2` | Apache License 2.0 |
| OkHttp | `com.squareup.okhttp3:okhttp` | `4.10.0` | Apache License 2.0 |
| PdfBox-Android | `com.tom-roush:pdfbox-android` | `2.0.27.0` | Apache License 2.0 |
| Google ML Kit Text Recognition | `com.google.mlkit:text-recognition` | `16.0.1` | Google ML Kit Terms of Service |
| JUnit 4 *(test)* | `junit:junit` | `4.13.2` | Eclipse Public License 1.0 |
| Robolectric *(test)* | `org.robolectric:robolectric` | `4.16.1` | MIT License |
| AndroidX Test (`core`, `runner`, `ext:junit`, `espresso-core`) *(test)* | `androidx.test:*` | `1.6.1` / `1.6.2` / `1.3.0` / `3.7.0` | Apache License 2.0 |
| Android Gradle Plugin / Kotlin / KSP *(build plugins)* | `com.android.application`, `org.jetbrains.kotlin.plugin.compose`, `com.google.devtools.ksp` | `9.1.1` / `2.4.21` / `2.3.14` | to be confirmed |
