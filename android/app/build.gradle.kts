import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val oldestAndroid = 26

/** Phones (arm64) and the emulator (x86_64), and what Rust calls them. */
val nativeTargets = mapOf("arm64-v8a" to "aarch64-linux-android", "x86_64" to "x86_64-linux-android")

android {
    namespace = "app.tinyasr.notes"
    compileSdk = 37
    ndkVersion = "25.2.9519653"

    defaultConfig {
        applicationId = "app.tinyasr.notes"
        minSdk = oldestAndroid
        targetSdk = 37
        versionCode = 20
        versionName = "0.13.0"
        // Libraries bring code for 32-bit phones too, which would let the app be installed where it can't run.
        ndk { abiFilters += nativeTargets.keys }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release key from keystore.properties (not in git): storeFile, storePassword, keyAlias, keyPassword.
    val releaseKey =
        rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
            val props = Properties().apply { file.inputStream().use { load(it) } }
            signingConfigs.create("release") {
                storeFile = rootProject.file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }

    buildTypes {
        release {
            // Without a release key: the debug key, which is fine for trying it but not for giving it to others.
            signingConfig = releaseKey ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures { compose = true }

    // the log of Android does nothing in tests
    testOptions { unitTests.isReturnDefaultValues = true }

    // notices that several libraries bring under the same name
    packaging { resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST") }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

/** Builds the Rust library for each of `nativeTargets`. */
abstract class CargoBuild @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Internal abstract val crate: DirectoryProperty

    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input abstract val targets: MapProperty<String, String>

    @get:Input abstract val api: Property<Int>

    @get:Internal abstract val ndk: DirectoryProperty

    @get:Internal abstract val cargoTarget: DirectoryProperty

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun build() {
        val host = ndk.dir("toolchains/llvm/prebuilt").get().asFile.listFiles().orEmpty().single { it.isDirectory }
        val windows = System.getProperty("os.name").startsWith("Windows")
        val clang = File(host, if (windows) "bin/clang.exe" else "bin/clang")
        val installed = File(System.getProperty("user.home"), if (windows) ".cargo/bin/cargo.exe" else ".cargo/bin/cargo")
        val cargo = if (installed.exists()) installed.path else "cargo"
        for ((abi, target) in targets.get()) {
            val name = target.uppercase().replace('-', '_')
            // 16 KB pages: Android 15 and later may use them
            val flags = "-Clink-arg=--target=$target${api.get()} -Clink-arg=-Wl,-z,max-page-size=16384"
            exec.exec {
                workingDir = crate.get().asFile
                environment("CARGO_TARGET_${name}_LINKER", clang.path)
                environment("CARGO_TARGET_${name}_RUSTFLAGS", flags)
                commandLine(cargo, "build", "--release", "--locked", "--lib", "--target", target, "--target-dir", cargoTarget.dir(target).get().asFile.path)
            }
            val built = cargoTarget.file("$target/$target/release/libtinynotes.so").get().asFile
            built.copyTo(output.file("$abi/libtinynotes.so").get().asFile, overwrite = true)
        }
    }
}

/** The list of languages, shared with the desktop apps. */
abstract class CopyCatalog : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val catalog: RegularFileProperty

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        catalog.get().asFile.copyTo(output.file("catalog.json").get().asFile, overwrite = true)
    }
}

val shared = rootProject.layout.projectDirectory.dir("..")
val nativeDir = rootProject.layout.projectDirectory.dir("native")

val cargoBuild =
    tasks.register<CargoBuild>("cargoBuild") {
        crate = nativeDir
        sources.from(
            nativeDir.dir("src"),
            nativeDir.file("Cargo.toml"),
            nativeDir.file("Cargo.lock"),
            shared.dir("vendor/tinyasr/src"),
            shared.dir("vendor/tinytranslate/src"),
            shared.file("speech/assets/silero_vad.onnx.gz"),
            shared.file("speech/assets/tinypar.tpar.gz"),
        )
        targets = nativeTargets
        api = oldestAndroid
        ndk = androidComponents.sdkComponents.ndkDirectory
        cargoTarget = nativeDir.dir("target")
    }
val copyCatalog = tasks.register<CopyCatalog>("copyCatalog") { catalog = shared.file("speech/assets/catalog.json") }

androidComponents.onVariants { variant ->
    variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoBuild, CargoBuild::output)
    variant.sources.assets?.addGeneratedSourceDirectory(copyCatalog, CopyCatalog::output)
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.service)
    implementation(libs.navigation.compose)
    // glass that things scroll behind
    implementation(libs.haze.blur)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.core.ktx)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    // only for asking about notes: Claude with its own library, others over plain HTTP
    implementation(libs.anthropic)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.ext)
    debugImplementation(libs.compose.ui.test.manifest)
}
