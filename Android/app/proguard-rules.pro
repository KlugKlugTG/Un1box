# Keep JNI bridge methods called from Kotlin and any native-referenced callbacks.
-keep class org.un1box.android.Native { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Smack (XMPP): keep SPI/service providers and parser classes discovered via ServiceLoader.
-keep class org.jivesoftware.smack.** { *; }
-keep class org.jivesoftware.smackx.** { *; }
-keep class org.xmlpull.v1.** { *; }
-keepnames class * implements org.jivesoftware.smack.xml.XmlPullParserFactory
-keepnames class * implements org.xmlpull.v1.XmlPullParser
-keepnames class * implements org.xmlpull.v1.XmlPullParserFactory
-dontwarn org.xmlpull.v1.**
-dontwarn org.jivesoftware.smack.**
