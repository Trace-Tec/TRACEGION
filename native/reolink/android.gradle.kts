// Applied by app/build.gradle.kts. Builds the Reolink live view from the Go here, for the two ARM ABIs: a program, named like a library so Android installs it.
val reolinkRoot = rootProject.file("native/reolink")
val reolinkSdk = File(extra["reolinkSdk"] as String)
val reolinkNdkVersion = extra["reolinkNdk"] as String
val reolinkGo = providers.environmentVariable("GO_EXECUTABLE").orElse("go")
val reolinkSystem = System.getProperty("os.name")
val reolinkHost = if (reolinkSystem.startsWith("Windows")) "windows-x86_64" else if (reolinkSystem.startsWith("Mac")) "darwin-x86_64" else "linux-x86_64"
val reolinkCompiler = if (reolinkSystem.startsWith("Windows")) ".cmd" else ""

val reolinkTasks = listOf(
    Triple("arm64-v8a", "arm64", "aarch64-linux-android"),
    Triple("armeabi-v7a", "arm", "armv7a-linux-androideabi")
).map { (abi, goArch, target) ->
    val output = layout.buildDirectory.file("generated/reolink/jniLibs/$abi/libnuvio_reolink.so")
    tasks.register<Exec>("buildReolink${goArch.replaceFirstChar { it.uppercase() }}") {
        workingDir(reolinkRoot)
        inputs.files(fileTree(reolinkRoot) { include("**/*.go", "go.mod"); exclude("**/*_test.go") })
        inputs.property("ndk", reolinkNdkVersion)
        outputs.file(output)
        environment("GOOS", "android")
        environment("GOARCH", goArch)
        environment("GOARM", "7")
        environment("CGO_ENABLED", "1")
        environment("CC", File(reolinkSdk, "ndk/$reolinkNdkVersion/toolchains/llvm/prebuilt/$reolinkHost/bin/${target}24-clang$reolinkCompiler").absolutePath)
        environment("CGO_LDFLAGS", "-Wl,-z,max-page-size=16384")
        commandLine(reolinkGo.get(), "build", "-trimpath", "-buildvcs=false", "-buildmode=pie",
            "-ldflags", "-s -w -buildid=", "-o", output.get().asFile.absolutePath, ".")
    }
}
tasks.named("preBuild") { dependsOn(reolinkTasks) }
