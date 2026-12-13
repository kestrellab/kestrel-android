// Google's copy of Maven Central, asked first: Maven Central often turns the build machines away (429).
fun RepositoryHandler.centralCopy() = maven("https://maven-central.storage-download.googleapis.com/maven2/")

pluginManagement {
    repositories { google(); centralCopy(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories { google(); centralCopy(); mavenCentral() }
}
rootProject.name = "KestrelLab"
include(":app")
