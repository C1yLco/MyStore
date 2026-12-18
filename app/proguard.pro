-dontobfuscate

# Disable ServiceLoader reproducibility-breaking optimizations
-keep class kotlinx.coroutines.CoroutineExceptionHandler
-keep class kotlinx.coroutines.internal.MainDispatcherFactory

-dontwarn kotlinx.serialization.KSerializer
-dontwarn kotlinx.serialization.Serializable
-dontwarn org.slf4j.impl.StaticLoggerBinder

# Offline translation (translate-kit, Mozilla's engine) ships no R8 rules of its own. Its native code
# reaches back into these classes by name: their native methods, and the constructors of the result
# types it builds. Renamed or dropped, the library fails to link or crashes on the first translation.
-keep class com.duckduckgo.translatekit.** { *; }
