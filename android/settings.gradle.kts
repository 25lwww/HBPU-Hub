pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/gradle-plugin") { isAllowInsecureProtocol = false }
        maven("https://maven.aliyun.com/repository/google") { isAllowInsecureProtocol = false }
        maven("https://maven.aliyun.com/repository/central") { isAllowInsecureProtocol = false }
        google(); mavenCentral(); gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google") { isAllowInsecureProtocol = false }
        maven("https://maven.aliyun.com/repository/central") { isAllowInsecureProtocol = false }
        google(); mavenCentral()
    }
}
rootProject.name = "JiangxiaHub"
include(":app")
