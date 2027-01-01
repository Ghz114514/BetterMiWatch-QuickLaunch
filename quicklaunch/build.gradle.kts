import java.security.MessageDigest

plugins {
    id("com.android.application")
    kotlin("android")
}
android {
    namespace = "com.ghzzz.bmw.ql"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ghzzz.bmw.ql"
        minSdk = 30
        targetSdk = 35
        // Both flavors and the local rollback builds use the same upgrade slot.
        versionCode = 14
        versionName = "1.0.0"
    }

    // The two test APKs update one another. A different applicationId would
    // invalidate Xiaomi's stored component and invalidate the experiment.
    flavorDimensions += "distribution"
    productFlavors {
        create("standalone") {
            dimension = "distribution"
            versionNameSuffix = "-q"
            buildConfigField("boolean", "PROBE", "false")
        }
        create("probe") {
            dimension = "distribution"
            versionNameSuffix = "-a"
            buildConfigField("boolean", "PROBE", "true")
        }
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        // Locally signed, compact test builds. Never ship the debug key as a release credential.
        create("beta") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("lsposed") {
            initWith(getByName("beta"))
            // AGP 8.7 initWith does not copy the resource shrinker setting.
            isShrinkResources = true
            versionNameSuffix = "-lsposed"
            proguardFile("src/lsposed/keep.pro")
        }
        create("lab") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".lab"
            versionNameSuffix = "-lab"
        }
    }
    listOf("lsposed", "lab", "testDebug").forEach {
        sourceSets.getByName(it).java.srcDirs("native/protocol", "src/bridge/kotlin")
    }
    sourceSets.getByName("lsposed").java.srcDir("native/host")
    sourceSets.getByName("testDebug").java.srcDirs("native/host", "src/lsposed/java/com/ghzzz/bmw/ql/identity", "src/lsposed/java/com/ghzzz/bmw/ql/nativeprefs")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "2g"
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            val sandbox = rootProject.file(".buildenv/robolectric")
            it.doFirst { check(sandbox.isDirectory || sandbox.mkdirs()) }
            // Robolectric takes a file lock in user.home even for already cached Android jars.
            it.systemProperty("user.home", sandbox.absolutePath)
            it.systemProperty("maven.repo.local", sandbox.absolutePath)
            it.systemProperty("quicklaunch.frames", layout.buildDirectory.dir("frames").get().asFile.absolutePath)
        }
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    // No framework implementation in any APK. The supplied API is checked before compilation.
    val modernApi = files(rootProject.file(".buildenv/native016/api-102.jar"))
    add("lsposedCompileOnly", modernApi)
    add("testDebugImplementation", modernApi)
    implementation(project(":domain"))
    implementation("androidx.datastore:datastore:1.1.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.customview:customview:1.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

val verifyHookSdk by tasks.registering {
    val sdk = rootProject.file(".buildenv/native016/api-102.jar")
    inputs.file(sdk).optional()
    doLast {
        check(sdk.isFile) { "Run Prepare-Native.ps1 from the repository root (original compile-only libxposed API 102)." }
        val hash = MessageDigest.getInstance("SHA-256").digest(sdk.readBytes())
        check(hash.joinToString("") { "%02X".format(it) } ==
            "A515DD7A53CD7A47C05E101DFF77D61ACB3091A97B20A885B9EA3494412DB985") {
            "Use the original compile-only libxposed API 102 jar."
        }
    }
}
tasks.matching { (it.name.startsWith("pre") && it.name.endsWith("LsposedBuild")) ||
    (it.name.startsWith("compile") && it.name.contains("DebugUnitTest")) }
    .configureEach { dependsOn(verifyHookSdk) }
