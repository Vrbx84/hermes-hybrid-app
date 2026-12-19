# Hermes Hybrid AI - ProGuard / R8 rules
# Keep LiteRT-LM native bindings and Room entities safe for future minified release builds.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.alam.hermeshybrid.memory.** { *; }
