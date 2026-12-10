# JNI bridge: keep native method names and the callback interface used from C++.
-keep class com.localmind.llm.LlamaNative { *; }
-keep interface com.localmind.llm.LlamaNative$TokenCallback { *; }
