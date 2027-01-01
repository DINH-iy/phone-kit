pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "PhoneKit"
include(":app", ":hidden", ":discover", ":parking")
project(":parking").projectDir = file("parking-app")
project(":hidden").projectDir = file("app/hidden")
