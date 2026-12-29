# Keep minimal debug metadata for readable crash stack traces without leaking paths.
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-renamesourcefileattribute SourceFile

# Moshi codegen (@JsonClass(generateAdapter = true)) & JSON field annotations
-keepclassmembers @com.squareup.moshi.JsonClass class * {
    <init>(...);
    @com.squareup.moshi.Json <fields>;
    @com.squareup.moshi.Json <methods>;
}
-keep class **JsonAdapter extends com.squareup.moshi.JsonAdapter {
    public <init>(com.squareup.moshi.Moshi);
    public <init>(com.squareup.moshi.Moshi, java.lang.reflect.Type[]);
}
-keepclassmembers class * extends com.squareup.moshi.JsonAdapter {
    public <init>(...);
}
-keep enum com.example.core.model.** { *; }

# Room entities, DAOs, database subclasses, and generated *_Impl classes
-keep @androidx.room.Entity class com.example.data.** { *; }
-keep @androidx.room.Dao interface com.example.data.** { *; }
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class com.example.data.*_Impl { *; }

# Firebase AI Logic (Gemini API) & App Check component/provider discovery
-keep class com.google.firebase.ai.** { *; }
-keep class com.google.firebase.appcheck.** { *; }
-keep class com.google.firebase.components.ComponentRegistrar { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar
-keepattributes *Annotation*

# Preserve Kotlin metadata required by reflection-based serializers (if referenced)
-keep class kotlin.Metadata { *; }

# Suppress benign warnings from optional compile-time annotations inside transitive JARs
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
