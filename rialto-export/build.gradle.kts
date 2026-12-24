plugins {
    id("dev.buijs.conventions.library")
    // The test contracts of the specification, which the round-trip tests export again.
    id("rialto-spec")
    // explicitApi, the ABI dump and the check that public classes are in an api package.
    id("rialto-api")
}

description = "Rialto code-first authoring: the contract exported from annotated Kotlin and Java sources"

dependencies {
    implementation(project(":rialto-io"))
    // Exposed: the export returns the contract model and its diagnostics.
    api(project(":rialto-core"))

    testImplementation(libs.bundles.test)
    testImplementation(kotlin("test"))
    // The annotations, for javac to compile the Java fixtures against.
    testImplementation(project(":rialto-annotations"))
}

tasks.test {
    // AnnotationSignatureTest holds the table of the export against the declarations of the annotations.
    inputs.dir("../rialto-annotations/src/main/kotlin").withPathSensitivity(PathSensitivity.RELATIVE)
    // AnnotationPlaceTest holds the places of the export against the table of the docs, and JavaExportTest exports its example.
    inputs.file("../docs/annotations.md").withPathSensitivity(PathSensitivity.RELATIVE)
    // OwnSourcesTest reads the Kotlin sources of every module.
    inputs.files(fileTree("..") { include("*/src/**/*.kt") }).withPathSensitivity(PathSensitivity.RELATIVE)
}

kover {
    reports {
        // Every line and branch is tested: a gap fails `check`.
        verify {
            rule {
                minBound(100, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.LINE)
                minBound(100, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.BRANCH)
            }
        }
    }
}
