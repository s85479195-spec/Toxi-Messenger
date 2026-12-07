<!--
SPDX-FileCopyrightText: 2026 Toxi contributors
SPDX-License-Identifier: GPL-3.0-only
-->

# Third-party notices

<!-- Generated from app/src/main/assets/licenses/components.json by `./gradlew :app:generateNotice`.
     Do not edit by hand: `./gradlew check` fails when this file and the list differ. -->

Toxi is licensed under the GNU General Public License, version 3 only ([LICENSE](LICENSE)). It is a
modified version of [aTox](https://github.com/evilcorpltd/aTox); see [README.md](README.md).

The components below are distributed as part of the Toxi APK. The same list, with the same licence
texts, is shown in the app under Settings, About, Open-source licences. Versions are the ones the
build resolves (`gradle/libs.versions.toml`, `scripts/native/versions.env`); tools that only run at
build or test time are not listed.

## Native code (linked into `libtox4j-c.so`)

| Component | Version | Licence | Copyright | Source | Licence text |
|---|---|---|---|---|---|
| c-toxcore (Tox core, audio/video and encrypted save) | 0.2.25 | GPL-3.0-or-later | Copyright 2016-2026 The TokTok team<br>Copyright 2013 Tox project | https://github.com/TokTok/c-toxcore | [GPL-3.0-only.txt](LICENSES/GPL-3.0-only.txt) |
| CMP (MessagePack implementation in C) | bundled with c-toxcore 0.2.25 | MIT | Copyright 2020-2024 Charles Gunyon | https://github.com/camgunz/cmp | [cmp-LICENSE.txt](third_party/notices/cmp-LICENSE.txt) |
| jvm-toxcore-c (tox4j, Java/Kotlin bindings for c-toxcore)<br>Commit after v0.2.0. The sources carry no copyright notice; the repository states GPL-3.0 in its LICENSE file without "or later". | 7c6b9a6fffbdac95dbe803c53ff0986a06f63385 | GPL-3.0-only | Copyright TokTok/jvm-toxcore-c contributors | https://github.com/TokTok/jvm-toxcore-c | [GPL-3.0-only.txt](LICENSES/GPL-3.0-only.txt) |
| libsodium | 1.0.22 | ISC | Copyright 2013-2026 Frank Denis | https://github.com/jedisct1/libsodium | [libsodium-LICENSE.txt](third_party/notices/libsodium-LICENSE.txt) |
| Opus audio codec | 1.6.1 | BSD-3-Clause | Copyright 2001-2023 Xiph.Org, Skype Limited, Octasic, Jean-Marc Valin, Timothy B. Terriberry, CSIRO, Gregory Maxwell, Mark Borgerding, Erik de Castro Lopo, Mozilla, Amazon | https://github.com/xiph/opus | [opus-COPYING.txt](third_party/notices/opus-COPYING.txt) |
| libvpx (VP8 video codec)<br>Built with scripts/native/patches/libvpx-android.patch. | 1.17.0 | BSD-3-Clause | Copyright 2010 The WebM Project authors | https://github.com/webmproject/libvpx | [libvpx-LICENSE.txt](third_party/notices/libvpx-LICENSE.txt)<br>[libvpx-PATENTS.txt](third_party/notices/libvpx-PATENTS.txt) |
| Protocol Buffers (C++ lite runtime) | 36.2 | BSD-3-Clause | Copyright 2008 Google Inc. | https://github.com/protocolbuffers/protobuf | [protobuf-LICENSE.txt](third_party/notices/protobuf-LICENSE.txt) |
| utf8_range | bundled with Protocol Buffers 36.2 | MIT | Copyright 2019 Yibo Cai<br>Copyright 2022 Google LLC | https://github.com/protocolbuffers/protobuf/tree/main/third_party/utf8_range | [utf8_range-LICENSE.txt](third_party/notices/utf8_range-LICENSE.txt) |
| Abseil C++ | 20250512.1 | Apache-2.0 | Copyright 2017 The Abseil Authors | https://github.com/abseil/abseil-cpp | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| LLVM libc++ and libc++abi (from the Android NDK) | NDK 29.0.14206865 | Apache-2.0 WITH LLVM-exception | Copyright The LLVM Project contributors | https://github.com/llvm/llvm-project | [llvm-libcxx-LICENSE.txt](third_party/notices/llvm-libcxx-LICENSE.txt)<br>[llvm-libcxxabi-LICENSE.txt](third_party/notices/llvm-libcxxabi-LICENSE.txt) |

## Fonts and icons

| Component | Version | Licence | Copyright | Source | Licence text |
|---|---|---|---|---|---|
| Inter (font)<br>Modified version: static weights, subset to Latin, Greek and Cyrillic (branding/make_fonts.py). The copyright year in the font is 2016, in its OFL.txt 2020. | 4.001 | OFL-1.1 | Copyright 2016 The Inter Project Authors (https://github.com/rsms/inter) | https://github.com/rsms/inter | [Inter-OFL.txt](third_party/fonts/Inter-OFL.txt) |
| Space Grotesk (font)<br>Modified version: static weights, subset to Latin, Greek and Cyrillic (branding/make_fonts.py). | 2.000 | OFL-1.1 | Copyright 2020 The Space Grotesk Project Authors (https://github.com/floriankarsten/space-grotesk) | https://github.com/floriankarsten/space-grotesk | [SpaceGrotesk-OFL.txt](third_party/fonts/SpaceGrotesk-OFL.txt) |
| Lucide (icons)<br>Converted to Android vector drawables with stroke width 1.8 (branding/make_ui_icons.py). | 1.88.0 | ISC AND MIT | Copyright 2026 Lucide Icons and Contributors<br>Copyright 2013-present Cole Bemis (icons derived from Feather) | https://github.com/lucide-icons/lucide | [LICENSE](third_party/lucide/LICENSE) |
| Material Design icons<br>Seven icons: attach_file, arrow_back, call, call_end, not_interested, qr_code, send. | not recorded (taken over from aTox) | Apache-2.0 | Copyright Google LLC | https://github.com/google/material-design-icons | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |

## Java and Kotlin libraries

The names in `code` are the Maven artifacts of the release runtime classpath.

| Component | Version | Licence | Copyright | Source | Licence text |
|---|---|---|---|---|---|
| AndroidX Activity<br>`androidx.activity:activity-compose`<br>`androidx.activity:activity-ktx`<br>`androidx.activity:activity` | 1.13.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Annotation<br>`androidx.annotation:annotation-jvm`<br>`androidx.annotation:annotation` | 1.10.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Annotation (annotation-experimental)<br>`androidx.annotation:annotation-experimental` | 1.5.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX AppCompat<br>`androidx.appcompat:appcompat-resources`<br>`androidx.appcompat:appcompat` | 1.8.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Architecture Components Core<br>`androidx.arch.core:core-common`<br>`androidx.arch.core:core-runtime` | 2.2.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Autofill<br>`androidx.autofill:autofill` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX CardView<br>`androidx.cardview:cardview` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Collection<br>`androidx.collection:collection-jvm`<br>`androidx.collection:collection-ktx`<br>`androidx.collection:collection` | 1.6.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Compose Animation<br>`androidx.compose.animation:animation-android`<br>`androidx.compose.animation:animation-core-android`<br>`androidx.compose.animation:animation-core`<br>`androidx.compose.animation:animation` | 1.13.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Compose Foundation<br>`androidx.compose.foundation:foundation-android`<br>`androidx.compose.foundation:foundation-layout-android`<br>`androidx.compose.foundation:foundation-layout`<br>`androidx.compose.foundation:foundation` | 1.13.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Compose Material (ripple)<br>`androidx.compose.material:material-ripple-android`<br>`androidx.compose.material:material-ripple` | 1.13.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Compose Material 3<br>`androidx.compose.material3:material3-android`<br>`androidx.compose.material3:material3-ripple-android`<br>`androidx.compose.material3:material3-ripple`<br>`androidx.compose.material3:material3` | 1.5.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Compose Runtime<br>`androidx.compose.runtime:runtime-android`<br>`androidx.compose.runtime:runtime-annotation-android`<br>`androidx.compose.runtime:runtime-annotation`<br>`androidx.compose.runtime:runtime-livedata`<br>`androidx.compose.runtime:runtime-retain-android`<br>`androidx.compose.runtime:runtime-retain`<br>`androidx.compose.runtime:runtime-saveable-android`<br>`androidx.compose.runtime:runtime-saveable`<br>`androidx.compose.runtime:runtime` | 1.13.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Compose UI<br>`androidx.compose.ui:ui-android`<br>`androidx.compose.ui:ui-geometry-android`<br>`androidx.compose.ui:ui-geometry`<br>`androidx.compose.ui:ui-graphics-android`<br>`androidx.compose.ui:ui-graphics`<br>`androidx.compose.ui:ui-text-android`<br>`androidx.compose.ui:ui-text`<br>`androidx.compose.ui:ui-unit-android`<br>`androidx.compose.ui:ui-unit`<br>`androidx.compose.ui:ui-util-android`<br>`androidx.compose.ui:ui-util`<br>`androidx.compose.ui:ui` | 1.13.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Concurrent<br>`androidx.concurrent:concurrent-futures` | 1.1.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX ConstraintLayout (constraintlayout-core)<br>`androidx.constraintlayout:constraintlayout-core` | 1.1.2 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/constraintlayout | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX ConstraintLayout<br>`androidx.constraintlayout:constraintlayout` | 2.2.2 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/constraintlayout | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX CoordinatorLayout<br>`androidx.coordinatorlayout:coordinatorlayout` | 1.1.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Core (core-viewtree)<br>`androidx.core:core-viewtree` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Core<br>`androidx.core:core-ktx`<br>`androidx.core:core` | 1.19.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX CursorAdapter<br>`androidx.cursoradapter:cursoradapter` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX CustomView (customview-poolingcontainer)<br>`androidx.customview:customview-poolingcontainer` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX CustomView<br>`androidx.customview:customview` | 1.2.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX View Binding<br>`androidx.databinding:viewbinding` | 9.5.3 | Apache-2.0 | Copyright The Android Open Source Project | https://android.googlesource.com/platform/frameworks/data-binding | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX DrawerLayout<br>`androidx.drawerlayout:drawerlayout` | 1.1.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX DynamicAnimation<br>`androidx.dynamicanimation:dynamicanimation` | 1.1.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Emoji2<br>`androidx.emoji2:emoji2-views-helper`<br>`androidx.emoji2:emoji2` | 1.7.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX ExifInterface<br>`androidx.exifinterface:exifinterface` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Fragment<br>`androidx.fragment:fragment-ktx`<br>`androidx.fragment:fragment` | 1.9.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Graphics<br>`androidx.graphics:graphics-shapes-android`<br>`androidx.graphics:graphics-shapes` | 1.0.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Graphics (graphics-path)<br>`androidx.graphics:graphics-path` | 1.1.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Interpolator<br>`androidx.interpolator:interpolator` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Lifecycle<br>`androidx.lifecycle:lifecycle-common-java8`<br>`androidx.lifecycle:lifecycle-common-jvm`<br>`androidx.lifecycle:lifecycle-common`<br>`androidx.lifecycle:lifecycle-livedata-core-ktx`<br>`androidx.lifecycle:lifecycle-livedata-core`<br>`androidx.lifecycle:lifecycle-livedata-ktx`<br>`androidx.lifecycle:lifecycle-livedata`<br>`androidx.lifecycle:lifecycle-process`<br>`androidx.lifecycle:lifecycle-runtime-android`<br>`androidx.lifecycle:lifecycle-runtime-compose-android`<br>`androidx.lifecycle:lifecycle-runtime-compose`<br>`androidx.lifecycle:lifecycle-runtime-ktx-android`<br>`androidx.lifecycle:lifecycle-runtime-ktx`<br>`androidx.lifecycle:lifecycle-runtime`<br>`androidx.lifecycle:lifecycle-service`<br>`androidx.lifecycle:lifecycle-viewmodel-android`<br>`androidx.lifecycle:lifecycle-viewmodel-ktx`<br>`androidx.lifecycle:lifecycle-viewmodel-savedstate-android`<br>`androidx.lifecycle:lifecycle-viewmodel-savedstate`<br>`androidx.lifecycle:lifecycle-viewmodel` | 2.11.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Loader<br>`androidx.loader:loader` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Navigation<br>`androidx.navigation:navigation-common-android`<br>`androidx.navigation:navigation-common`<br>`androidx.navigation:navigation-fragment`<br>`androidx.navigation:navigation-runtime-android`<br>`androidx.navigation:navigation-runtime`<br>`androidx.navigation:navigation-ui` | 2.10.2 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX NavigationEvent<br>`androidx.navigationevent:navigationevent-android`<br>`androidx.navigationevent:navigationevent-compose-android`<br>`androidx.navigationevent:navigationevent-compose`<br>`androidx.navigationevent:navigationevent` | 1.1.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Preference<br>`androidx.preference:preference` | 1.2.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX ProfileInstaller<br>`androidx.profileinstaller:profileinstaller` | 1.4.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX RecyclerView<br>`androidx.recyclerview:recyclerview` | 1.2.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Resource Inspection<br>`androidx.resourceinspection:resourceinspection-annotation` | 1.0.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Room<br>`androidx.room:room-common-jvm`<br>`androidx.room:room-common`<br>`androidx.room:room-ktx`<br>`androidx.room:room-runtime-android`<br>`androidx.room:room-runtime` | 2.8.5 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX SavedState<br>`androidx.savedstate:savedstate-android`<br>`androidx.savedstate:savedstate-compose-android`<br>`androidx.savedstate:savedstate-compose`<br>`androidx.savedstate:savedstate-ktx`<br>`androidx.savedstate:savedstate` | 1.5.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX SlidingPaneLayout<br>`androidx.slidingpanelayout:slidingpanelayout` | 1.2.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX SQLite<br>`androidx.sqlite:sqlite-android`<br>`androidx.sqlite:sqlite-framework-android`<br>`androidx.sqlite:sqlite-framework`<br>`androidx.sqlite:sqlite` | 2.7.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX App Startup<br>`androidx.startup:startup-runtime` | 1.1.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Tracing<br>`androidx.tracing:tracing-android`<br>`androidx.tracing:tracing` | 2.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Transition<br>`androidx.transition:transition` | 1.5.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX VectorDrawable<br>`androidx.vectordrawable:vectordrawable-animated`<br>`androidx.vectordrawable:vectordrawable` | 1.1.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX VersionedParcelable<br>`androidx.versionedparcelable:versionedparcelable` | 1.1.1 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX ViewPager<br>`androidx.viewpager:viewpager` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX ViewPager2<br>`androidx.viewpager2:viewpager2` | 1.0.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| AndroidX Window<br>`androidx.window:window-core-android`<br>`androidx.window:window-core`<br>`androidx.window:window` | 1.5.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/androidx/androidx | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| Material Components for Android<br>`com.google.android.material:material` | 1.14.0 | Apache-2.0 | Copyright The Android Open Source Project | https://github.com/material-components/material-components-android | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| Dagger<br>`com.google.dagger:dagger` | 2.55 | Apache-2.0 | Copyright The Dagger Authors | https://github.com/google/dagger | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| Error Prone annotations<br>`com.google.errorprone:error_prone_annotations` | 2.15.0 | Apache-2.0 | Copyright The Error Prone Authors | https://github.com/google/error-prone | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| Guava ListenableFuture<br>`com.google.guava:listenablefuture` | 1.0 | Apache-2.0 | Copyright The Guava Authors | https://github.com/google/guava | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| Protocol Buffers (Java lite runtime)<br>`com.google.protobuf:protobuf-javalite` | 4.36.2 | BSD-3-Clause | Copyright 2008 Google Inc. | https://github.com/protocolbuffers/protobuf | [protobuf-LICENSE.txt](third_party/notices/protobuf-LICENSE.txt) |
| OkHttp<br>`com.squareup.okhttp3:okhttp` | 3.10.0 | Apache-2.0 | Copyright Square, Inc. | https://github.com/square/okhttp | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| Okio<br>`com.squareup.okio:okio` | 1.14.0 | Apache-2.0 | Copyright Square, Inc. | https://github.com/square/okio | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| Picasso<br>`com.squareup.picasso:picasso` | 2.8 | Apache-2.0 | Copyright Square, Inc. | https://github.com/square/picasso | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| QR Code generator library<br>`io.nayuki:qrcodegen` | 1.8.0 | MIT | Copyright 2022 Project Nayuki | https://github.com/nayuki/QR-Code-generator | [qrcodegen-LICENSE.txt](third_party/notices/qrcodegen-LICENSE.txt) |
| Jakarta Dependency Injection API<br>`jakarta.inject:jakarta.inject-api` | 2.0.1 | Apache-2.0 | Copyright 2009 The JSR-330 Expert Group<br>Copyright the respective authors (Eclipse Jakarta Dependency Injection project) | https://github.com/eclipse-ee4j/injection-api | [jakarta-inject-NOTICE.md](third_party/notices/jakarta-inject-NOTICE.md)<br>[Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| javax.inject (JSR-330)<br>`javax.inject:javax.inject` | 1 | Apache-2.0 | Copyright 2009 The JSR-330 Expert Group | https://github.com/javax-inject/javax-inject | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| SQLCipher for Android (with SQLCipher core, SQLite and LibTomCrypt)<br>`net.zetetic:sqlcipher-android` | 4.21.0 | BSD-3-Clause | Copyright 2008-2025 Zetetic LLC<br>Copyright The Android Open Source Project (Java classes taken over from AOSP, Apache-2.0) | https://github.com/sqlcipher/sqlcipher-android | [LICENSE](third_party/sqlcipher/LICENSE) |
| JetBrains Java annotations<br>`org.jetbrains:annotations` | 23.0.0 | Apache-2.0 | Copyright JetBrains s.r.o. | https://github.com/JetBrains/java-annotations | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| Kotlin standard library<br>`org.jetbrains.kotlin:kotlin-stdlib` | 2.2.20 | Apache-2.0 | Copyright JetBrains s.r.o. and Kotlin Programming Language contributors | https://github.com/JetBrains/kotlin | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| kotlinx.coroutines<br>`org.jetbrains.kotlinx:kotlinx-coroutines-android`<br>`org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm`<br>`org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.11.0 | Apache-2.0 | Copyright JetBrains s.r.o. and contributors | https://github.com/Kotlin/kotlinx.coroutines | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| kotlinx.serialization<br>`org.jetbrains.kotlinx:kotlinx-serialization-core-jvm`<br>`org.jetbrains.kotlinx:kotlinx-serialization-core` | 1.7.3 | Apache-2.0 | Copyright JetBrains s.r.o. and contributors | https://github.com/Kotlin/kotlinx.serialization | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |
| JSpecify annotations<br>`org.jspecify:jspecify` | 1.0.0 | Apache-2.0 | Copyright The JSpecify Authors | https://github.com/jspecify/jspecify | [Apache-2.0.txt](LICENSES/Apache-2.0.txt) |

## Not third-party, but not settled either

The brand and mascot art (launcher icons, logos, mascot pictures) was supplied by the product owner
as generated concept art without a stated author or licence
([branding/asset-pack/PROVENANCE.md](branding/asset-pack/PROVENANCE.md)). It is marked
`LicenseRef-Toxi-brand-art-unclarified` in [REUSE.toml](REUSE.toml) until that is settled.
