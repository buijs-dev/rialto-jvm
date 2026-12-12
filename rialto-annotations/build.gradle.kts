import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("dev.buijs.conventions.library")
}

description = "Annotations from which Rialto exports a contract (code-first authoring)"

// The annotations are compiled into the application that uses them, which may run an older Java than Rialto's tools
// do: they are class files of Java 17, the first long-term release with records, which the Java export reads.
val applicationJava = JavaVersion.VERSION_17

java {
    sourceCompatibility = applicationJava
    targetCompatibility = applicationJava
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(applicationJava.majorVersion)
        // Compiled against the API of that Java as well, not only into its class files.
        freeCompilerArgs.add("-Xjdk-release=${applicationJava.majorVersion}")
    }
}

tasks.jar {
    manifest {
        // Its name on the module path, which Java names in `import module dev.buijs.rialto.annotations;`.
        attributes("Automatic-Module-Name" to "dev.buijs.rialto.annotations")
    }
}
