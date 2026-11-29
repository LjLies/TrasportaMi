// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

plugins {
    id("com.android.application") version "9.5.3" apply false
    // Compose compiler; also pins the Kotlin version AGP's built-in Kotlin support uses
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
