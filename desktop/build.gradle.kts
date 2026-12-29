import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0"
}

val windows = System.getProperty("os.name").startsWith("Windows")
val platform = if (windows) "windows-x86_64" else "linux-x86_64"

// Only the plain C libraries are taken out of these, for this computer. None of their Java code is used.
val natives: Configuration by configurations.creating { isTransitive = false }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("org.apache.pdfbox:pdfbox:2.0.37")
    implementation("net.java.dev.jna:jna:5.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.runtime:jbr-api:1.12.0")
    natives("dev.nucleusframework:pdfium-jvm:161.0.8218.0")
    natives("org.bytedeco:tesseract:5.5.3-1.5.14:$platform")
    natives("org.bytedeco:leptonica:1.87.0-1.5.14:$platform")
    testImplementation("junit:junit:4.13.2")
}

kotlin { jvmToolchain(21) }

val android = rootDir.resolve("../app/src")
val appFiles = layout.buildDirectory.dir("app-files")

/** Everything the app reads at run time: native libraries, and what it shares with the Android app. */
val prepareAppFiles by tasks.registering(Sync::class) {
    into(appFiles)
    into("common") {
        from(android.resolve("main/assets/docx_viewer")) { into("docx_viewer") }
        from(android.resolve("main/assets/text_faces")) { into("text_faces") }
        from(android.resolve("main/assets/licenses")) { into("licenses") }
        from("licenses") { into("licenses") }
        from("../LICENSE") { into("licenses") }
        from("../docs/NOTICE.md") { into("licenses") }
        from(android.resolve("fdroid/assets/tessdata")) { into("tessdata") }
        from({ natives.map { zipTree(it) } }) {
            include(if (windows) "pdfium/native/win32-x86-64/pdfium.dll" else "pdfium/native/linux-x86-64/libpdfium.so")
            include("org/bytedeco/*/$platform/*.dll", "org/bytedeco/*/$platform/*.so*")
            exclude("**/*jni*")
            eachFile { path = "common/native/$name" }
            includeEmptyDirs = false
        }
    }
}

tasks.processResources {
    from(android.resolve("main/res/font")) { into("font") }
    from("../docs/Folix-icon.svg")
}

tasks.test {
    dependsOn(prepareAppFiles)
    systemProperty("folix.files", appFiles.get().dir("common").asFile.path)
}

compose.desktop.application {
    mainClass = "folix.MainKt"
    jvmArgs += listOf("-Xmx1500m", "-Dfile.encoding=UTF-8")
    nativeDistributions {
        targetFormats(TargetFormat.Msi)
        packageName = "Folix"
        packageVersion = project.property("FOLIX_VERSION") as String
        description = "Folix"
        vendor = "Mohammed Arshadullah"
        licenseFile = rootDir.resolve("../LICENSE")
        appResourcesRootDir = appFiles
        modules("java.net.http", "java.instrument", "java.management", "java.naming", "jdk.unsupported", "jdk.accessibility", "jdk.crypto.ec")
        fileAssociation(mimeType = "application/pdf", extension = "pdf", description = "PDF document", windowsIconFile = rootDir.resolve("icons/folix.ico"))
        windows {
            iconFile = rootDir.resolve("icons/folix.ico")
            // For one person, so that nobody has to be an administrator.
            perUserInstall = true
            menu = true
            shortcut = true
            dirChooser = false
            // Never change this: it is how Windows knows that a new version replaces the old one.
            upgradeUuid = "2be25874-7e62-44d7-baec-2bf3592ec39d"
        }
    }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(prepareAppFiles) }
