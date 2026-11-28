plugins {
    base
}

/**
 * The release workflow reads four things from this file: the version to publish, whether it is a
 * release or a beta, whether GitHub marks that release as a prerelease, and the changelog entry that
 * goes with it. Doing it here instead of in the workflow keeps the shell in the workflow to a single
 * line, and the same task can be run locally to see exactly what a release would publish.
 */
val releaseMetadata = layout.buildDirectory.dir("release")

val artifactVersion = providers.gradleProperty("luau.artifactVersion").get()

/** Semantic version, with an optional prerelease and build part: `1.2.3`, `1.2.3-rc.1`, `1.2.3+5`. */
val semanticVersion = Regex("""^(0|[1-9][0-9]*)\.([0-9]+)\.([0-9]+)(-[0-9A-Za-z.-]+)?(\+[0-9A-Za-z.-]+)?$""")

val changelogFile = layout.projectDirectory.file("CHANGELOG.md")

val writeReleaseMetadata by tasks.registering {
    group = "release"
    description = "Writes the version, the release type and the changelog entry of the version being released."
    inputs.property("version", artifactVersion)
    inputs.file(changelogFile)
    outputs.dir(releaseMetadata)

    doLast {
        val match = checkNotNull(semanticVersion.matchEntire(artifactVersion)) {
            "luau.artifactVersion is not a semantic version: $artifactVersion"
        }
        val (major, _, _, prerelease) = match.destructured

        // A 0.x version and a prerelease are published as a beta, like the project has done so far.
        val releaseType = if (major == "0" || prerelease.isNotEmpty()) "beta" else "release"

        val entry = changelogEntry(changelogFile.asFile.readText(), artifactVersion)
        val outputDirectory = releaseMetadata.get().asFile
        outputDirectory.deleteRecursively()
        outputDirectory.mkdirs()
        val changelogOutput = outputDirectory.resolve("changelog.md")
        changelogOutput.writeText(entry)

        // The workflow appends this file to the step outputs, one `key=value` per line, so a value
        // has to stay on a single line and a path is better off without backslashes.
        outputDirectory.resolve("outputs.properties").writeText(
            """
            |version=$artifactVersion
            |version_type=$releaseType
            |github_prerelease=${releaseType != "release"}
            |changelog_file=${changelogOutput.absolutePath.replace('\\', '/')}
            |""".trimMargin(),
        )
    }
}

/**
 * Returns the section of [changelog] that describes [version]: everything below the heading
 * `## <version>` up to the next heading.
 */
fun changelogEntry(changelog: String, version: String): String {
    val heading = Regex("""^## (.+?)\s*$""", RegexOption.MULTILINE)
    val headings = heading.findAll(changelog).toList()
    val start = headings.indexOfFirst { it.groupValues[1] == version }
    check(start >= 0) {
        "CHANGELOG.md has no section for version $version, which luau.artifactVersion names. " +
            "Add a '## $version' section that describes what changed for users."
    }
    val bodyStart = headings[start].range.last + 1
    val bodyEnd = headings.getOrNull(start + 1)?.range?.first ?: changelog.length
    val body = changelog.substring(bodyStart, bodyEnd).trim()
    check(body.isNotEmpty()) {
        "The '## $version' section of CHANGELOG.md is empty."
    }
    // The newest entry has to come first, so a reader sees the latest release at the top.
    check(start == 0) {
        "The '## $version' section of CHANGELOG.md is not the first one. " +
            "New versions go on top of the file."
    }
    return body
}
