plugins {
    id("dev.buijs.conventions.coverage")
}

dependencies {
    kover(project(":rialto-core"))
    kover(project(":rialto-export"))
}
