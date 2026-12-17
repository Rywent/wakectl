import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.wakectl"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "dev.wakectl"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures { compose = true }
}

dependencies {
    implementation(libs.ssh.jsch)
    runtimeOnly(libs.ssh.crypto)
    implementation(libs.terminal.connectbot)

    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)

    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.hilt.navigation.compose)

    testImplementation(libs.junit)
}

abstract class AboutAssets : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val documents: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val fileSystem: FileSystemOperations

    @TaskAction
    fun copyDocuments() {
        fileSystem.sync {
            from(documents)
            into(outputDirectory.dir("about"))
        }
    }
}

androidComponents {
    onVariants { variant ->
        val suffix = variant.name.replaceFirstChar { it.uppercase() }
        val assets = tasks.register<AboutAssets>("copy${suffix}AboutAssets") {
            documents.from(rootProject.file("../README.md"), rootProject.file("../esp32wakectl/SETTINGS.md"),
                rootProject.file("JetBrainsMono-OFL.txt"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(assets, AboutAssets::outputDirectory)
    }
}
