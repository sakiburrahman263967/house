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
        maven(url = "https://mpvrex.github.io/mpvRex-libmpv")
        maven(url = "https://www.jitpack.io") {
            content {
                includeGroup("com.github.sfsakhawat999")
            }
        }
    }
}
rootProject.name = "MyMovieHouse"
include(":app")
