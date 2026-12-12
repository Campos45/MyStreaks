# Keep attributes required by Gson, Retrofit, and readable crash stack traces
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keepattributes SourceFile,LineNumberTable

# Gson & App Models / Sync DTOs
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep class pt.ipt.mystreaks.data.model.** { *; }
-keep class pt.ipt.mystreaks.data.MyFullBackup { *; }
-keep class pt.ipt.mystreaks.data.Imported* { *; }
-keep class pt.ipt.mystreaks.sync.*Request { *; }
-keep class pt.ipt.mystreaks.sync.*Response { *; }
-keep class pt.ipt.mystreaks.sync.*Dto { *; }
-keep class pt.ipt.mystreaks.sync.VaultConfig { *; }
-keep class pt.ipt.mystreaks.sync.SyncResult { *; }
-keep class pt.ipt.mystreaks.sync.AuthClientIds { *; }
-keep class pt.ipt.mystreaks.sync.SyncPreview* { *; }
-keep class pt.ipt.mystreaks.sync.RemotePreviewCandidate { *; }
-keep class pt.ipt.mystreaks.sync.LocalCheckpointInfo { *; }
-keep class pt.ipt.mystreaks.sync.ImportStats { *; }
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# Room
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# Retrofit & OkHttp
-keep interface pt.ipt.mystreaks.sync.SyncApiService { *; }
-keepclassmembers interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn retrofit2.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn kotlin.Unit

# BouncyCastle (used for Argon2id key derivation in CryptoManager)
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters* { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn java.lang.management.**

# Credential Manager & Google Identity
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn androidx.credentials.**
-dontwarn com.google.android.libraries.identity.googleid.**

# UI libraries (Lottie & SwipeLayout)
-keep class com.airbnb.lottie.** { *; }
-keep class com.zerobranch.layout.** { *; }
