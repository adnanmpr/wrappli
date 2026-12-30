import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "net.wzmn.wrappli.manager"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "net.wzmn.wrappli"
        // Android 9. What it lacks is behind version checks (lint, NewApi, finds a missing one).
        minSdk = 28
        targetSdk = 36
        versionCode = 56
        // Only for test builds: a newer number, so a launcher that keeps old icons draws them again.
        (findProperty("wrappli.versionCode") as String?)?.let { versionCode = it.toInt() }
        versionName = "0.1.14-beta.4"
        (findProperty("wrappli.versionName") as String?)?.let { versionName = it }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            vcsInfo.include = false
            // Release signing comes from keystore.properties (git-ignored), see docs/RELEASING.md.
            signingConfig = releaseSigning()
        }
        // The release build (R8 and all), as a separate app signed with the debug key, to check on
        // a phone that shrinking broke nothing, next to the installed manager.
        create("smoke") {
            initWith(getByName("release"))
            applicationIdSuffix = ".smoke"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    // The template is an APK already; compressing it again gains nothing.
    androidResources {
        noCompress += "apk"
        // Android 13+ lists the app's languages in its per-app language setting.
        generateLocaleConfig = true
    }

    packaging {
        resources {
            // BouncyCastle jars each carry these; they are not needed at runtime.
            excludes += listOf(
                "META-INF/versions/*/OSGI-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA",
                // Duplicate license files of several jars. TODO: show third-party licenses in an About screen.
                "META-INF/LICENSE*", "META-INF/NOTICE*",
            )
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

/**
 * Signing config from the properties file named by `WRAPPLI_KEYSTORE`, else `keystore.properties`
 * in the project; null (unsigned release) when there is none. `storeFile` is relative to that file.
 */
fun releaseSigning(): com.android.build.api.dsl.ApkSigningConfig? {
    val f = System.getenv("WRAPPLI_KEYSTORE")?.let(::File) ?: rootProject.file("keystore.properties")
    if (!f.exists()) return null
    val p = Properties().apply { f.inputStream().use { load(it) } }
    return android.signingConfigs.create("release") {
        storeFile = f.absoluteFile.parentFile.resolve(p.getProperty("storeFile"))
        storePassword = p.getProperty("storePassword")
        keyAlias = p.getProperty("keyAlias")
        keyPassword = p.getProperty("keyPassword")
        enableV1Signing = false
        enableV2Signing = true
        enableV3Signing = true
    }
}

/** Puts the release build of :shell into manager's assets as `template.apk`. */
abstract class CopyShellTemplate : DefaultTask() {
    @get:InputDirectory abstract val apkDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun copy() {
        val apk = apkDir.get().asFile.listFiles { f -> f.extension == "apk" }!!.single()
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        apk.copyTo(File(out, "template.apk"))
    }
}

val copyShellTemplate = tasks.register<CopyShellTemplate>("copyShellTemplate") {
    dependsOn(":shell:assembleRelease")
    apkDir.set(project(":shell").layout.buildDirectory.dir("outputs/apk/release"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyShellTemplate, CopyShellTemplate::outputDir)
    }
}

dependencies {
    implementation(project(":apkengine"))
    implementation(project(":webmanifest"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.coroutines.android)
    implementation(libs.webkit)
    testImplementation(libs.junit)
}
