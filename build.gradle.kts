plugins {
    id("dev.buijs.conventions.coverage")
}

// The coverage report of the whole project, which CI uploads: every module with code to test. The annotations have
// none, only declarations.
dependencies {
    kover(project(":rialto-core"))
    kover(project(":rialto-export"))
    kover(project(":rialto-cli"))
    kover(project(":rialto-gradle-plugin"))
    kover(project(":rialto-io"))
}

kover {
    reports {
        filters {
            // See rialto-cli: `main` only exits with the code of `run`, which the tests call in process.
            excludes { classes("dev.buijs.rialto.cli.MainKt") }
        }
    }
}
