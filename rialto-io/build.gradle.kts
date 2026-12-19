plugins {
    id("dev.buijs.conventions.library")
    // explicitApi, the ABI dump and the check that public classes are in an api package.
    id("rialto-api")
}

description = "Rialto I/O: writing files atomically, relative paths and readable file system messages"

dependencies {
    testImplementation(libs.bundles.test)
    testImplementation(kotlin("test"))
}

kover {
    reports {
        verify {
            rule {
                minBound(100, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.LINE)
                minBound(100, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.BRANCH)
            }
        }
    }
}
