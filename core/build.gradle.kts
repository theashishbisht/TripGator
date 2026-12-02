import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

// Shared by the Android app (jvm target) and the iOS app (TripGatorCore.xcframework).
// iOS targets build only on macOS (GitHub Actions); on Windows/Linux they are skipped.
plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

kotlin {
    jvm {
        testRuns["test"].executionTask.configure { useJUnitPlatform() }
    }

    val xcf = XCFramework("TripGatorCore")
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "TripGatorCore"
            isStatic = true
            xcf.add(this)
        }
    }

    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

// Keep `./gradlew :core:test` working (CI, docs): it runs the shared tests on the JVM.
tasks.register("test") {
    group = "verification"
    description = "Runs the core unit tests on the JVM."
    dependsOn("jvmTest")
}

tasks.withType<KotlinJvmCompile>().configureEach { compilerOptions.jvmTarget.set(JvmTarget.JVM_17) }
tasks.withType<JavaCompile>().configureEach { options.release.set(17) }
