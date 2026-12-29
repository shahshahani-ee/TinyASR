# An annotation that is only there when a library Anthropic's one uses is built.
-dontwarn com.google.auto.value.AutoValue

# Called or made by name from the Rust library (native/src/lib.rs).
-keep class app.tinyasr.notes.engine.EngineException { <init>(java.lang.String); }
-keep class app.tinyasr.notes.engine.Native { native <methods>; }
-keep interface app.tinyasr.notes.engine.AudioSource { *; }
-keep interface app.tinyasr.notes.engine.WordSink { *; }
-keepclassmembers class * implements app.tinyasr.notes.engine.AudioSource { short[] next(); }
-keepclassmembers class * implements app.tinyasr.notes.engine.WordSink { void on*(...); }
