# R8 rules for the release build. Each rule says why it exists; a rule
# nobody can explain is a rule nobody dares remove.
#
# Libraries that ship their own consumer rules (Compose, AndroidX, ML Kit,
# kotlinx.serialization, Ktor) are not repeated here.

# --- Onyx pen SDK -----------------------------------------------------------
# Kept whole, on purpose, for the first R8 release. The SDK is obfuscated
# already, sparsely documented, talks to the firmware through reflection and
# hidden APIs, and serialises its own beans with fastjson2 by reflection. A
# wrong cut here is a pen that silently stops inking — found only with a
# stylus on the glass. Narrowing this is a later, measured step.
-keep class com.onyx.** { *; }
-keep interface com.onyx.** { *; }

# fastjson2 reads the Onyx beans' fields by reflection.
-keep class com.alibaba.fastjson2.** { *; }

# MMKV: JNI. Native code looks Java methods up by name.
-keep class com.tencent.mmkv.** { *; }

# Installed at startup so the Onyx SDK may call hidden APIs.
-keep class org.lsposed.hiddenapibypass.** { *; }

# --- Crash reports ----------------------------------------------------------
# Keep file names and line numbers so a stack trace in the diagnostic log or
# in Play Vitals can be read back through the uploaded mapping file.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- Classes that do not exist on Android, referenced from paths never taken
# Ktor's debugger detector asks the JVM's management API, which Android does
# not have; it only matters when running under IntelliJ's debugger.
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
# joda-time (pulled in by the Onyx SDK) annotates with joda-convert, an
# optional library nothing here uses. Annotations only; no runtime path.
-dontwarn org.joda.convert.FromString
-dontwarn org.joda.convert.ToString
