plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}
kotlin { jvmToolchain(21); compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
sourceSets.main { resources.srcDir(rootDir.resolve("../shared")); resources.include("coach/*.json") } // a szabályok és küszöbök a PC-vel közösek
dependencies {
    api(libs.serialization)
    testImplementation(libs.junit)
}
tasks.test {
    // a Python-oldallal közös tesztadatok
    inputs.dir(rootDir.resolve("../shared"))
    systemProperty("shared.dir", rootDir.resolve("../shared").absolutePath)
}
