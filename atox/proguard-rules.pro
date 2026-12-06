# SPDX-FileCopyrightText: 2026 aTox Modern contributors
# SPDX-License-Identifier: GPL-3.0-only

# Optional dependencies of OkHttp (via Picasso) that are not on the classpath.
# The rules for the Tox bindings come with the :tox4j module.
-dontwarn javax.annotation.Nullable
-dontwarn org.conscrypt.Conscrypt
-dontwarn org.conscrypt.OpenSSLProvider
