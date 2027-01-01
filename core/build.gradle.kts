import android.databinding.tool.ext.capitalizeUS
import com.github.kr328.golang.GolangBuildTask
import com.github.kr328.golang.GolangPlugin
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

plugins {
    kotlin("android")
    id("com.android.library")
    id("kotlinx-serialization")
    id("golang-android")
}

val golangSource = file("src/main/golang/native")

fun resolveCoreVersion(): String {
    val submoduleDir = file("src/foss/golang/clash")
    fun runGit(vararg args: String): String = runCatching {
        val pb = ProcessBuilder(listOf("git") + args)
            .directory(submoduleDir)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
        val proc = pb.start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        if (proc.waitFor() == 0) out else ""
    }.getOrDefault("")

    val fullHash = runGit("log", "-1", "--format=%H")
    val shortHash = if (fullHash.length >= 7) fullHash.substring(0, 7) else "unknown"
    val rawBranch = if (shortHash != "unknown") {
        runGit("branch", "-r", "--contains", shortHash)
            .lineSequence()
            .map { it.trim().removePrefix("origin/") }
            .firstOrNull { it.isNotEmpty() && !it.contains("->") }
            ?: "alpha"
    } else {
        "alpha"
    }
    val compileTime = SimpleDateFormat("yyMMdd", Locale.US).format(Date())
    return "${rawBranch}_${shortHash}_${compileTime}".replace(Regex("\\s+"), "")
}

val resolvedCoreVersion = resolveCoreVersion()

golang {
    sourceSets {
        create("alpha") {
            tags.set(listOf("foss","with_gvisor","cmfa"))
            srcDir.set(file("src/foss/golang"))
        }
        create("meta") {
            tags.set(listOf("foss","with_gvisor","cmfa"))
            srcDir.set(file("src/foss/golang"))
        }
        all {
            fileName.set("libclash.so")
            packageName.set("cfa/native")
        }
    }
}

android {
    defaultConfig {
        buildConfigField("String", "CORE_VERSION", "\"$resolvedCoreVersion\"")
    }

    productFlavors {
        all {
            externalNativeBuild {
                cmake {
                    arguments("-DGO_SOURCE:STRING=${golangSource}")
                    arguments("-DGO_OUTPUT:STRING=${GolangPlugin.outputDirOf(project, null, null)}")
                    arguments("-DFLAVOR_NAME:STRING=$name")
                }
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}

dependencies {
    testImplementation(libs.junit)
    implementation(project(":common"))

    implementation(libs.androidx.core)
    implementation(libs.kotlin.coroutine)
    implementation(libs.kotlin.serialization.json)
}

afterEvaluate {
    tasks.withType(GolangBuildTask::class.java).forEach {
        it.inputs.dir(golangSource)
    }
}

val abis = listOf("arm64-v8a" to "Arm64V8a", "armeabi-v7a" to "ArmeabiV7a", "x86" to "X86", "x86_64" to "X8664")

androidComponents.onVariants { variant ->
    val cmakeName = if (variant.buildType == "debug") "Debug" else "RelWithDebInfo"

    abis.forEach { (abi, goAbi) ->
        tasks.configureEach {
            if (name.startsWith("buildCMake$cmakeName[$abi]")) {
                dependsOn("externalGolangBuild${variant.name.capitalizeUS()}$goAbi")
                println("Set up dependency: $name -> externalGolangBuild${variant.name.capitalizeUS()}$goAbi")
            }
        }
    }
}
