# R8 / ProGuard optimization & keep rules for ScribeForge

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve AndroidSVG internal classes used via reflection/CSS parsing
-keep class com.caverock.androidsvg.** { *; }
-dontwarn com.caverock.androidsvg.**

# Preserve Room database, entities, and DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }

# Preserve MCP server, tools, and JSON models
-keep class com.jua.wbeditor.mcp.** { *; }
-dontwarn com.jua.wbeditor.mcp.**

