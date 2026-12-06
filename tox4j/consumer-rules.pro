# SPDX-FileCopyrightText: 2026 aTox Modern contributors
# SPDX-License-Identifier: GPL-3.0-only

# libtox4j-c creates exceptions by class name (cpp/util/exceptions.cpp):
# "im/tox/tox4j/<module>/exceptions/Tox<Name>Exception", its nested "$Code"
# enum through valueOf(String) and the (Code) constructor, plus
# ToxKilledException(String). Renaming or removing any of these would make
# native errors disappear or crash, so all of them keep their names.
-keep class im.tox.tox4j.exceptions.** { *; }
-keep class im.tox.tox4j.*.exceptions.** { *; }

# The JNI entry points are matched by class and method name.
-keepclasseswithmembernames,includedescriptorclasses class im.tox.tox4j.impl.jni.** {
    native <methods>;
}
