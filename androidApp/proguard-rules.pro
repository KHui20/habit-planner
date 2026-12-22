# R8 rules of the release build (D36). Dependencies bring their own consumer rules (Compose, AndroidX, SQLDelight,
# kotlinx-coroutines, kotlinx-serialization) and AGP derives the manifest-component rules; only what this app needs on
# top of them is listed here.

# Readable crash reports: keep file names and line numbers in the dex, then hide the real file name.
# Decode a stack trace with the committed mapping (see README, "Decoding a release crash").
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# SQLDelight schema (create + the 1 -> 2 migration of D24) and database implementation: reached by plain calls today, but
# this is the code that protects Kyle's data, so R8 may neither inline, merge nor strip it. The generated *Queries and row
# classes are ordinary static references and are shrunk normally.
-keep class com.kyle.planner.db.PlannerDatabase { *; }
-keep class com.kyle.planner.db.PlannerDatabase$* { *; }
-keep class com.kyle.planner.db.shared.** { *; }
