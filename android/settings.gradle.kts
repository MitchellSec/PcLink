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

rootProject.name = "PcLink"

include(
    ":app",
    ":core:model",
    ":core:designsystem",
    ":core:network",
    ":core:security",
    ":core:data",
    ":features:auth",
    ":features:home",
    ":features:devices",
    ":features:control",
    ":features:files",
    ":features:settings",
    ":features:tools",
)
