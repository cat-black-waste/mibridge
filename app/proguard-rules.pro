# ---------- kotlinx.serialization ----------
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class io.github.catblackwaste.mibridge.**$$serializer { *; }
-keepclassmembers class io.github.catblackwaste.mibridge.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.catblackwaste.mibridge.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---------- Compose ----------
-keep class androidx.compose.runtime.** { *; }
-dontwarn androidx.compose.**

# ---------- ADB / 反射面很小的自研类 ----------
-keep class io.github.catblackwaste.mibridge.core.** { *; }

# ---------- 通用优化 ----------
-allowaccessmodification
-repackageclasses
-optimizations !code/simplification/arithmetic,!code/simplification/cast,!field/*,!class/merging/*
-optimizationpasses 5
