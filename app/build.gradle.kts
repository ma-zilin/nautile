import java.io.FileInputStream
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// release 签名只从仓库外读取（默认 ~/.config/nautile/keystore.properties）；
// 文件缺失时跳过 release 变体，保证他人构建不受影响，且仓库内不出现真实路径或口令。
val releaseKeystorePropertiesFile = File(System.getProperty("user.home"), ".config/nautile/keystore.properties")
val releaseKeystoreProperties = Properties().apply {
    if (releaseKeystorePropertiesFile.isFile) {
        FileInputStream(releaseKeystorePropertiesFile).use { load(it) }
    }
}
val hasReleaseSigning = releaseKeystorePropertiesFile.isFile &&
    !releaseKeystoreProperties.getProperty("storeFile").isNullOrBlank()
val aiHarnessAcceptance = providers.gradleProperty("nautileAiHarnessAcceptance").orNull == "true"

android {
    namespace = "io.github.mazilin.nautile"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.mazilin.nautile"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["nautileAppLabel"] = "@string/app_name"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystoreProperties.getProperty("storeFile"))
                storePassword = releaseKeystoreProperties.getProperty("storePassword")
                keyAlias = releaseKeystoreProperties.getProperty("keyAlias")
                keyPassword = releaseKeystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            if (aiHarnessAcceptance) {
                applicationIdSuffix = ".aiharness"
                manifestPlaceholders["nautileAppLabel"] = "Nautile AI 验收"
            }
        }
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // Compose Preview 的 generateComposePreviewRunfiles 需要单测可见 Android 资源；
    // 缺该配置时 `./gradlew :app:tasks --all` 会失败。
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    // Room schema 作为 androidTest 资源，供 MigrationTestHelper 读取（06-STO-01/02）。
    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variantBuilder ->
        // 没有仓库外密钥时不生成 release 变体
        variantBuilder.enable = hasReleaseSigning
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

// 当前状态：已启用 Room/KSP，schemaLocation 指向 app/schemas（T-04 起导出 version 1）；T-047 探针已删除。
dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.room.testing)
}

// Room schema 导出到 app/schemas，纳入版本控制；不关闭导出（06-STO-01）。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// T-060：仅对齐 androidTest 类路径。room-migration 2.8.5 需要 kotlinx-serialization 1.8.1，
// app 运行时仍由 savedstate 1.4.0 使用 1.7.3；这里不改 app 运行时依赖。
configurations.matching { it.name.contains("AndroidTest") }.configureEach {
    resolutionStrategy {
        val serialization = libs.versions.kotlinxSerialization.get()
        force(
            "org.jetbrains.kotlinx:kotlinx-serialization-core:$serialization",
            "org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:$serialization",
            "org.jetbrains.kotlinx:kotlinx-serialization-json:$serialization",
            "org.jetbrains.kotlinx:kotlinx-serialization-json-jvm:$serialization",
            "org.jetbrains.kotlinx:kotlinx-serialization-bom:$serialization",
        )
    }
}
