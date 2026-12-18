import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

fun git(vararg args: String) = providers.exec {
    workingDir(rootDir)
    commandLine("git", *args)
}.standardOutput.asText.get().trim()

val buildNumber = providers.gradleProperty("mj.versionCode").orNull ?: git("rev-list", "--count", "HEAD")
val revision = git("rev-parse", "--short", "HEAD")
val signingFile = rootProject.file("keystore.properties")
val signing = Properties().apply {
    if (signingFile.isFile) signingFile.reader(Charsets.UTF_8).use { load(it) }
}
val signingReady = listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all {
    !signing.getProperty(it).isNullOrBlank()
}

android {
    namespace = "mj.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.linshui.mahjong"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber.toIntOrNull()?.takeIf { it in 1..2_100_000_000 }
            ?: throw GradleException("mj.versionCode 必须是 1 至 2100000000 之间的整数")
        versionName = "0.1.$buildNumber+$revision"
        // 登录页可修改，此处仅为默认值。开发阶段为本机局域网地址。
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"${providers.gradleProperty("mj.serverUrl").getOrElse("http://192.168.10.40:18300")}\"")
    }

    signingConfigs {
        if (signingReady) {
            create("release") {
                storeFile = rootProject.file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            it.systemProperty("roborazzi.test.record", "true")
            it.maxHeapSize = "1g"
        }
    }

    packaging {
        resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/*.kotlin_module")
    }
}

// 只在构建 release 时检查，未配置签名的开发机仍可跑 debug 和单元测试。
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        if (!signingReady) {
            throw GradleException("仓库根目录缺少有效的 keystore.properties，请运行 tools/build-release.sh 或恢复签名备份")
        }
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":shared"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.websockets)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(kotlin("test"))
    testImplementation(libs.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
}
