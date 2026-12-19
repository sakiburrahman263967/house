pluginManagement {
    repositories {
        google {
            content {
                excludeGroup("com.google.devtools.ksp")
            }
        }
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
                includeGroup("com.github.ZHINFINITY")
            }
        }
    }
}
rootProject.name = "MyMovieHouse"
include(":app")
