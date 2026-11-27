# Disable ProGuard bytecode optimization (still performs full class/method shrinking).
# ProGuard 7.8.0's VariableOptimizer crashes with StackGeneralizationException on
# Compose-compiled lambdas (e.g. itemsIndexed).
-dontoptimize

# Suppress warnings for optional/platform-specific references in third-party libraries

# OkHttp optional Android / TLS provider adapters
-dontwarn okhttp3.internal.platform.**
-dontwarn android.**
-dontwarn dalvik.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# Apache Commons Logging (transitive via PDFBox) optional logging/servlet adapters
-dontwarn org.apache.commons.logging.impl.**
-dontwarn org.apache.avalon.framework.logger.**
-dontwarn org.apache.log.**
-dontwarn org.apache.log4j.**
-dontwarn org.apache.logging.log4j.**
-dontwarn javax.servlet.**

# Apache PDFBox optional BouncyCastle encryption and polymorphic MethodHandle.invokeExact
-dontwarn org.apache.pdfbox.io.IOUtils
-dontwarn org.apache.pdfbox.pdmodel.encryption.**

# Keep JNI, ServiceLoader, and reflection-based runtime dependencies

# SQLite JDBC (SQLDelight) - DriverManager SPI + native JNI callbacks
-keep class * implements java.sql.Driver { *; }
-keep class org.sqlite.** { *; }
-dontwarn org.sqlite.**

# SLF4J ServiceLoader providers (e.g. slf4j-nop)
-keep class org.slf4j.** { *; }

# Ktor client/server engines and serialization SPI
-keep class io.ktor.** { *; }

# Apache Commons Logging reflective factory/loggers used by PDFBox
-keep class org.apache.commons.logging.LogFactory { *; }
-keep class org.apache.commons.logging.impl.LogFactoryImpl { *; }
-keep class org.apache.commons.logging.impl.Jdk14Logger { *; }
-keep class org.apache.commons.logging.impl.SimpleLog { *; }
-keep class org.apache.commons.logging.impl.NoOpLog { *; }

# ImageIO ServiceLoader SPI providers (e.g. jai-imageio-core) loaded by IIORegistry on ImageIO.<clinit>
-keep class * extends javax.imageio.spi.IIOServiceProvider { *; }
-keep class com.github.jaiimageio.** { *; }
