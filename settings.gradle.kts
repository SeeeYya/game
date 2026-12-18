pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "linshui-mahjong"

include(":rules", ":shared", ":server")

// Android 模块需要 SDK。未配置 ANDROID_HOME 或 local.properties 时跳过，便于只跑 JVM 模块。
if (System.getenv("ANDROID_HOME") != null || file("local.properties").exists()) {
    include(":android")
}
