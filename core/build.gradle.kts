import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }
}

tasks.register<JavaExec>("runDemo") {
    group = "application"
    description = "Runs the CLI EngineDemo using MockAudioInputSource"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("com.android.kissi.core.EngineDemoKt")
}

tasks.register<JavaExec>("runEval") {
    group = "verification"
    description = "Runs the synthetic sanity benchmark comparing legacy vs Phase 4 detector"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("com.android.kissi.core.DetectorEvaluatorKt")
}
