-dontwarn io.github.libxposed.annotation.**
-adaptresourcefilecontents META-INF/xposed/java_init.list
-keep,allowoptimization,allowobfuscation public class * extends io.github.libxposed.api.XposedModule {
    public <init>();
}
-keep class com.mijiadirect.coui.xposed.** { *; }
-keep class com.mijiadirect.coui.tile.** { *; }
-keep class com.mijiadirect.coui.ipc.MijiaDirectProvider { *; }
