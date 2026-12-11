# R8 rules of the release build (AGP's proguard-android-optimize.txt comes first).

# gomobile: libgojni.so finds these classes and members by name through JNI (go.Seq, go.Universe,
# go.error and the generated bindings of package core), so R8 must neither rename nor remove them.
-keep class go.** { *; }
-keep class io.github.ray.greatpowers.engine.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# kotlinx.serialization ships its own R8 rules in the library jar; nothing extra is needed here.
