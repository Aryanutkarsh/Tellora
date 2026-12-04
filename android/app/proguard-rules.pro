# Tellora release build: R8 keep rules.

# Ktor references optional JVM classes that don't exist on Android.
-dontwarn java.lang.management.**
-dontwarn org.slf4j.**
-dontwarn io.ktor.utils.io.jvm.javaio.**

# Classes Android instantiates by name from the manifest are kept by AAPT's
# generated rules; nothing here should need reflection beyond that.

# Remote control: the helper process is started by name with app_process
# (com.tellora.android.helper.Helper main), never referenced from the app's
# entry points, so R8 would otherwise drop or rename it. Its overrides of
# hidden framework methods (ShellEnvironment's context) must keep their names.
-keep class com.tellora.android.helper.** { *; }
