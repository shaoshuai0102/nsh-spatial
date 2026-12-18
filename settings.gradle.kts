pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven {
            url = uri("https://artifact.bytedance.com/repository/Volcengine")
            name = "VolcengineMaven"
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://artifact.bytedance.com/repository/Volcengine")
            name = "VolcengineMaven"
        }
    }
}

rootProject.name = "nsh-spatial"
include(":nsh-window-android")
include(":nsh-compose-renderer")
include(":nsh-spatial-pico")
include(":sample-app")
