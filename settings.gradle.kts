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
rootProject.name = "fedora-family"
include(":family")
// The home hub, a server for a container on an always-on computer. It shares the app's model, protocol and hub.
include(":familyhub")
project(":familyhub").projectDir = file("family/server")
