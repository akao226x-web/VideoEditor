plugins {
    id("com.android.application") version "8.13.0" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
}

// In CI, when the build fails, the compiler messages are pushed to the branch "build-errors",
// so they can be read without opening the job log.
if (System.getenv("GITHUB_ACTIONS") == "true") {
    val captured = StringBuffer()
    val listener = org.gradle.api.logging.StandardOutputListener { captured.append(it) }
    logging.addStandardOutputListener(listener)
    logging.addStandardErrorListener(listener)
    // The compiler writes its messages while its own task runs, so every task of the app is listened to
    subprojects {
        tasks.configureEach {
            logging.addStandardOutputListener(listener)
            logging.addStandardErrorListener(listener)
        }
    }
    gradle.buildFinished {
        if (failure != null) {
            runCatching {
                val text = "FAILURE: $failure\n\n" + captured.toString().takeLast(60000)
                val file = File.createTempFile("errors", ".txt").apply { writeText(text) }
                val script = """
                    set -e
                    blob=${'$'}(git hash-object -w ${file.absolutePath})
                    tree=${'$'}(printf '100644 blob %s\terrors.txt\n' "${'$'}blob" | git mktree)
                    commit=${'$'}(git -c user.name=ci -c user.email=ci@example.com commit-tree "${'$'}tree" -m "build errors")
                    git push origin "${'$'}commit:refs/heads/build-errors" --force
                """.trimIndent()
                ProcessBuilder("bash", "-c", script).directory(rootDir).redirectErrorStream(true).start().waitFor()
            }
        }
    }
}
