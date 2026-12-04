# R8 rules for the PC Link app. Retrofit, OkHttp, kotlinx.serialization, Hilt and Compose ship their own
# consumer rules; these only cover what reflection or serialization needs beyond them.

# Readable crash stack traces (no secrets in them; mapping.txt stays with the build).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Wire DTOs and protocol envelopes are (de)serialized by name: keep them and their generated serializers.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-keep,includedescriptorclasses class dev.pclink.core.model.** { *; }
-keepclassmembers class dev.pclink.core.model.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# Retrofit service interfaces (suspend functions use generic Continuation signatures).
-keep,allowobfuscation interface dev.pclink.core.network.PcLinkApi
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
