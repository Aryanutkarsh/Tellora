# Tellora release build: R8 keep rules.

# Ktor references optional JVM classes that don't exist on Android.
-dontwarn java.lang.management.**
-dontwarn org.slf4j.**
-dontwarn io.ktor.utils.io.jvm.javaio.**

# Classes Android instantiates by name from the manifest are kept by AAPT's
# generated rules; nothing here should need reflection beyond that.
