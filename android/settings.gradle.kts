pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        // a sherpa-onnx (Apache-2.0) csak a GitHub-kiadásában érhető el; az ujjlenyomatát a gradle/verification-metadata.xml rögzíti
        exclusiveContent {
            forRepository {
                ivy("https://github.com/k2-fsa/sherpa-onnx/releases/download") {
                    patternLayout { artifact("v[revision]/[artifact]-[revision].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeGroup("com.k2fsa") }
        }
    }
}
rootProject.name = "RunnerAPP"
include(":core", ":app")
