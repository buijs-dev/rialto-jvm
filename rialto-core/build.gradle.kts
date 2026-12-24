plugins {
    id("dev.buijs.conventions.library")
    // The test contracts and the JSON Schema of the specification.
    id("rialto-spec")
    // explicitApi, the ABI dump and the check that public classes are in an api package.
    id("rialto-api")
}

description = "Rialto tooling: the contract model, loading, bundling and validation of contracts"

dependencies {
    implementation(project(":rialto-io"))
    // Exposed: the contract model and diagnostics carry Jackson 3 nodes.
    api(libs.jackson.databind)
    implementation(libs.jackson.dataformat.yaml)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.json.schema.validator)
    // ECMA-262 regular expressions for `pattern` (K2.6), in the JSON Schema and for defaults: the version the
    // validator is built against.
    implementation("org.jruby.joni:joni:2.2.6")

    testImplementation(libs.bundles.test)
    testImplementation(kotlin("test"))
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
