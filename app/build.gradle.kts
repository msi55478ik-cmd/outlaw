import java.util.Properties
import org.gradle.api.tasks.Sync

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("io.github.takahirom.roborazzi")
}

val testSecrets = Properties().apply {
    val secretsFile = rootProject.file("test-secrets.properties")
    if (secretsFile.isFile) secretsFile.inputStream().use(::load)
}
val playBuild = providers.gradleProperty("playBuild").orNull?.toBoolean() == true ||
    providers.gradleProperty("playFeasibility").orNull?.toBoolean() == true
val privacyPolicyUrl = providers.gradleProperty("privacyPolicyUrl").orNull
    ?: "https://outlaw.sites.tab.bot/confidentialite.html"
// Fork: own application id, own release key, own update channel.
val brand = Properties().apply { rootProject.file("brand.properties").inputStream().use(::load) }
// Preview (off by default): -PoutlawPreview=true builds <applicationId>.preview labelled « Outlaw 0.5 »,
// a separate app that installs beside the release (own data dir, own PRoot tmp path).
val outlawPreview = providers.gradleProperty("outlawPreview").orNull?.toBoolean() == true
val appId = providers.gradleProperty("hciAppId").orNull
    ?: (brand.getProperty("applicationId") + if (outlawPreview) ".preview" else "")
// Lane B (1.0 = a NEW app ci.outlaw.harness): its OWN release key, generated outside the repo and stored like 0.4.x's
// (a local keystore.properties: storeFile, storePassword, keyAlias, keyPassword). OUTLAW_KEYSTORE_PROPERTIES names it.
// The 0.4.x key's variable (HCI_KEYSTORE_PROPERTIES) is deliberately NOT read: the old key can never sign this app.
val releaseKeystoreProps = Properties().apply {
    val path = providers.environmentVariable("OUTLAW_KEYSTORE_PROPERTIES").orNull
    if (!path.isNullOrBlank() && file(path).isFile) file(path).inputStream().use(::load)
}
val hasReleaseSigning = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    .all { !releaseKeystoreProps.getProperty(it).isNullOrBlank() }
val uploadStorePath = providers.environmentVariable("MH_UPLOAD_STORE_FILE").orNull
val uploadStorePassword = providers.environmentVariable("MH_UPLOAD_STORE_PASSWORD").orNull
val uploadKeyAlias = providers.environmentVariable("MH_UPLOAD_KEY_ALIAS").orNull
val uploadKeyPassword = providers.environmentVariable("MH_UPLOAD_KEY_PASSWORD").orNull
val hasUploadSigning = listOf(
    uploadStorePath,
    uploadStorePassword,
    uploadKeyAlias,
    uploadKeyPassword,
).all { !it.isNullOrBlank() }
// Lane B: Outlaw's mirror of the same sha256-pinned runtime bundles, tried first (RuntimeBundleUrls); upstream is the fallback.
val runtimeMirrorBaseUrl = "https://outlaw.sites.tab.bot/runtime/runtime-2026.09.4"
val runtimeReleaseBaseUrl =
    "https://github.com/techjarves/Mobile-Harness/releases/download/runtime-2026.09.4"
// Our own Ubuntu 24.04 core bundle (scripts/runtime-bundles/build-core-qemu.sh) is hosted with the APKs.
val coreReleaseBaseUrl = "https://outlaw.sites.tab.bot/files"
// Upstream runtime bundles (Ubuntu core, Python, Android tools…) are sha256-pinned
// release assets of the MIT upstream project; they are reused as-is.
// The app update manifest is OUR channel only: never offer upstream APKs, which are
// signed with a different key and use a different application id. 1.0 (ci.outlaw.harness) has its own channel under
// /app/; the 0.4.x manifest (/update.json) is never read by this app. An empty -PhciUpdateManifestUrl= disables it.
val appUpdateManifestUrl = providers.gradleProperty("hciUpdateManifestUrl").orNull
    ?: "https://outlaw.sites.tab.bot/app/update.json"
val runtimeBundleDir = rootProject.layout.projectDirectory.dir("dist/runtime-bundles")
val generatedRuntimeAssets = layout.buildDirectory.dir("generated/runtime-assets")

val prepareBundledAgentAssets = tasks.register<Sync>("prepareBundledAgentAssets") {
    // Antigravity CLI is no longer embedded: the app downloads Google's latest official
    // linux-arm64 build (sha512 from Google's manifest) at install time.
    into(generatedRuntimeAssets.map { it.dir("shared/runtime") })
}

val prepareOfflineRuntimeAssets = tasks.register<Sync>("prepareOfflineRuntimeAssets") {
    from(
        runtimeBundleDir.file("pocketdev-core-arm64-2026.09.5.tar.zst"),
        runtimeBundleDir.file("pocketdev-claude-arm64-2026.09.1.tar.zst"),
        runtimeBundleDir.file("pocketdev-python-arm64-2026.09.2.tar.zst"),
        runtimeBundleDir.file("pocketdev-android-arm64-2026.09.1.tar.zst"),
        runtimeBundleDir.file("pocketdev-dsh-arm64-2026.09.1.tar.zst"),
    )
    into(generatedRuntimeAssets.map { it.dir("offline/runtime") })
}

fun buildConfigString(value: String): String =
    "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

android {
    namespace = "com.jarves.mh"
    compileSdk = 36
    // NDK 28 emits flexible-page-size binaries for the static PRoot loader.
    // NDK 26 accepted the max-page-size flag but still produced 4 KiB LOAD
    // segments, which crash under 16 KiB Android runtimes. Builders may still
    // override this explicitly with -PmhNdkVersion=<version>.
    ndkVersion = providers.gradleProperty("mhNdkVersion").orNull ?: "28.2.13676358"

    signingConfigs {
        if (hasReleaseSigning) {
            create("hciRelease") {
                storeFile = file(releaseKeystoreProps.getProperty("storeFile"))
                storePassword = releaseKeystoreProps.getProperty("storePassword")
                keyAlias = releaseKeystoreProps.getProperty("keyAlias")
                keyPassword = releaseKeystoreProps.getProperty("keyPassword")
            }
        }
        if (hasUploadSigning) {
            create("upload") {
                storeFile = rootProject.file(checkNotNull(uploadStorePath))
                storePassword = checkNotNull(uploadStorePassword)
                keyAlias = checkNotNull(uploadKeyAlias)
                keyPassword = checkNotNull(uploadKeyPassword)
            }
        }
    }

    defaultConfig {
        applicationId = appId
        minSdk = 28
        // The direct APK retains the proven target-28 PRoot execution path. The
        // Play build targets current Android while its runtime path is validated.
        targetSdk = if (playBuild) 36 else 28
        // Keep literal defaults so F-Droid's static manifest parser can detect
        // the tagged release. Gradle properties may still override Play builds.
        // 1.0 is a NEW app (ci.outlaw.harness), not an update of 0.4.x: its own version line starts at 1.
        versionCode = 59
        versionName = "0.2.7"
        providers.gradleProperty("appVersionCode").orNull?.toIntOrNull()?.let { versionCode = it }
        providers.gradleProperty("appVersionName").orNull?.let { versionName = it }

        ndk.abiFilters += "arm64-v8a"
        externalNativeBuild {
            cmake {
                arguments += "-DAPP_DATA_TMP=/data/data/$appId/cache/"
            }
        }

        manifestPlaceholders["appLabel"] = if (outlawPreview) "Outlaw 0.5" else "@string/app_name"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        buildConfigField("boolean", "IS_PLAY_BUILD", playBuild.toString())
        buildConfigField("String", "PRIVACY_POLICY_URL", buildConfigString(privacyPolicyUrl))
        buildConfigField("String", "CORE_RELEASE_BASE_URL", buildConfigString(coreReleaseBaseUrl))
        buildConfigField("String", "RUNTIME_MIRROR_BASE_URL", buildConfigString(runtimeMirrorBaseUrl))

        buildConfigField(
            "String",
            "TEST_OPENROUTER_API_KEY",
            "\"\"",
        )
    }

    flavorDimensions += "runtimeDelivery"
    productFlavors {
        create("online") {
            dimension = "runtimeDelivery"
            buildConfigField("boolean", "OFFLINE_RUNTIME_BUNDLES", "false")
            buildConfigField("String", "RUNTIME_RELEASE_BASE_URL", buildConfigString(runtimeReleaseBaseUrl))
            buildConfigField("String", "APP_UPDATE_MANIFEST_URL", buildConfigString(appUpdateManifestUrl))
            buildConfigField("String", "APP_VARIANT", "\"online\"")
        }
        create("offline") {
            dimension = "runtimeDelivery"
            buildConfigField("boolean", "OFFLINE_RUNTIME_BUNDLES", "true")
            buildConfigField("String", "RUNTIME_RELEASE_BASE_URL", buildConfigString(runtimeReleaseBaseUrl))
            buildConfigField("String", "APP_UPDATE_MANIFEST_URL", buildConfigString(appUpdateManifestUrl))
            buildConfigField("String", "APP_VARIANT", "\"offline\"")
        }
    }

    sourceSets.getByName("offline").assets.srcDir(generatedRuntimeAssets.map { it.dir("offline") })
    sourceSets.getByName("main").assets.srcDir(generatedRuntimeAssets.map { it.dir("shared") })
    // Critic F4 S9: the direct battery-optimisation request (its permission) only outside Play.
    if (!playBuild) listOf("online", "offline").forEach { sourceSets.getByName(it).manifest.srcFile("src/sideload/AndroidManifest.xml") }

    buildTypes {
        debug {
            buildConfigField(
                "String",
                "TEST_OPENROUTER_API_KEY",
                buildConfigString(testSecrets.getProperty("openrouter.apiKey", "")),
            )
        }
        release {
            // R8 + resource shrinking: smaller APK and faster start on 4 GB phones (itel P55+).
            // -PhciMinify=false builds the unminified fallback APK (outlaw-<ver>-full.apk) with the same key.
            val hciMinify = providers.gradleProperty("hciMinify").orNull?.toBoolean() ?: true
            isMinifyEnabled = hciMinify
            isShrinkResources = hciMinify
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("hciRelease")
            } else if (hasUploadSigning) {
                signingConfig = signingConfigs.getByName("upload")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // P11 (IH10, 2026-10-17): every lane's test JVM fits the shared 8 GB build box. IH9 measured a 1g test heap
        // with one fork at peak test RSS ~1.2 GB (was 1536m + OOM-ABORTs at the 700 MB watchdog). forkEvery is opt-in
        // per run (-Poutlaw.test.forkEvery=30 for the large ui/screenshot suites) because it slows the small suites.
        unitTests.all {
            it.maxHeapSize = "1g"
            it.maxParallelForks = 1
            (project.findProperty("outlaw.test.forkEvery") as String?)?.toLongOrNull()?.takeIf { n -> n > 0 }
                ?.let { n -> it.setForkEvery(n) }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        // arm64 only on purpose: the bundled proot/Linux runtime has no x86_64 build.
        disable += "ChromeOsAbiSupport"
        // B0 (0.5): new checks shipped by Compose UI 1.11's lint jar flag 31 existing getString() calls on
        // LocalContext (mostly inside onClick/Toast lambdas) and one Locale.getDefault() number format. The app
        // overrides LocalContext with its in-app-language context, so moving to LocalResources is a behaviour
        // change, not a mechanical bump: kept visible as warnings for lane T/S to migrate.
        warning += setOf("LocalContextGetResourceValueCall", "NonObservableLocale")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    packaging.resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    packaging.jniLibs.useLegacyPackaging = true
    androidResources.noCompress += "zst"
}

tasks.matching { it.name.startsWith("mergeOffline") && it.name.endsWith("Assets") }
    .configureEach { dependsOn(prepareOfflineRuntimeAssets) }

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }
    .configureEach { dependsOn(prepareBundledAgentAssets) }

tasks.matching { it.name.contains("lint", ignoreCase = true) }
    .configureEach { dependsOn(prepareBundledAgentAssets) }

tasks.matching { it.name.contains("Offline") && it.name.contains("lint", ignoreCase = true) }
    .configureEach { dependsOn(prepareOfflineRuntimeAssets) }

tasks.register("playReadinessCheck") {
    group = "verification"
    description = "Checks configuration required before uploading an Outlaw Play bundle."
    doLast {
        check(playBuild) { "Run with -PplayBuild=true." }
        check(privacyPolicyUrl.startsWith("https://")) {
            "privacyPolicyUrl must be a public HTTPS URL."
        }
        check(hasUploadSigning) {
            "Set MH_UPLOAD_STORE_FILE, MH_UPLOAD_STORE_PASSWORD, MH_UPLOAD_KEY_ALIAS, and MH_UPLOAD_KEY_PASSWORD."
        }
    }
}

dependencies {
    // B0 (0.5): newest BOM on AGP 8.13 / compileSdk 36 (Compose 1.11.4). BOM 2026.09 = Compose 1.12 needs AGP 9.1 +
    // compileSdk 37: a 0.6 item (ADR 0005b).
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    // Installs the baseline profile (src/main/baseline-prof.txt) on sideloaded installs, where no store does it.
    implementation("androidx.profileinstaller:profileinstaller:1.4.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    // Lane N (ADR 0002): Poste / Mission / Agent / Réglages routes, deep links, back stack saved across process death.
    // 2.8.9: its transitive lifecycle/activity/compose floors are all below ours (no version bump elsewhere).
    implementation("androidx.navigation:navigation-compose:2.8.9")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.apache.commons:commons-compress:1.27.1")
    // 2.2 « jeux Android »: signs the APK Godot exports unsigned, in the app (Apache-2.0, Google's apksigner library).
    implementation("com.android.tools.build:apksig:8.13.2")
    implementation("com.github.luben:zstd-jni:1.5.7-12@aar")
    // Glass (ADR 0005): Haze = tier B backdrop blur, Backdrop = tier A lens. Wired by lane M.
    // Newest versions that need no compileSdk 37 / Compose 1.12 (Haze 1.7.3 and 2.x do; ADR 0005b).
    implementation("dev.chrisbanes.haze:haze:1.7.2")
    implementation("io.github.kyant0:backdrop:1.0.6")
    // 0.2.2 builder #3 (root, Guest « utilise des bibliothèques de composants »): Coil 3 for the search cards' favicons and
    // compose-shimmer for their loading line — both Apache-2.0.
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    // 0.2.7 item 2 (DEMANDES A3 « les agents doivent pouvoir envoyer des GIF »): animated GIF / WebP in the thread
    // (AnimatedImageDecoder, registered by Coil 3's service loader).
    implementation("io.coil-kt.coil3:coil-gif:3.3.0")
    implementation("com.valentinilk.shimmer:compose-shimmer:1.3.3")
    // 0.2.5 (Guest 6 nov. 10:55, raw LaTeX in the group room): math drawn natively — huarangmeng/latex (MIT, KaTeX metrics
    // and fonts). 1.6.3 is the last line on Compose 1.10 (1.7.0 needs Compose 1.12 / compileSdk 37, ADR 0005b); its
    // coroutines 1.11 are left out so the app keeps the coroutines it is tested on.
    implementation("io.github.huarangmeng:latex-renderer:1.6.3") { exclude(group = "org.jetbrains.kotlinx") }
    implementation("io.github.huarangmeng:latex-fonts-katex:1.6.3") { exclude(group = "org.jetbrains.kotlinx") }
    // 0.2.5 item 10b (Omarchy: 100 % local dictation): Vosk (Apache-2.0) + JNA (Apache-2.0 / LGPL-2.1, used under Apache-2.0).
    implementation("com.alphacephei:vosk-android:0.3.75")
    implementation("net.java.dev.jna:jna:5.18.1@aar")

    testImplementation("junit:junit:4.13.2")
    // Screenshot tests: every screen rendered to PNG on the JVM (Robolectric native graphics).
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.76.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.76.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.json:json:20250107")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
