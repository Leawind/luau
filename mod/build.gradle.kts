import java.util.Properties
import java.util.zip.ZipFile
import net.darkhax.curseforgegradle.TaskPublishCurseForge
import org.gradle.api.file.DuplicatesStrategy

plugins {
    `java-library`
    id("com.modrinth.minotaur") version "2.10.0"
    id("net.darkhax.curseforgegradle") version "1.3.33"
}

// The mod is the library's packaging and is released from the same tag, so it takes the
// library's coordinates rather than keeping its own.
group = providers.gradleProperty("luau.group").get()
version = providers.gradleProperty("luau.artifactVersion").get()

val modId = providers.gradleProperty("mod.id").get()
val modName = providers.gradleProperty("mod.name").get()
val modAuthor = providers.gradleProperty("mod.author").get()
val modDescription = providers.gradleProperty("mod.description").get()
val modLogo = providers.gradleProperty("mod.logo").get()
val modLicense = providers.gradleProperty("mod.license").get()
val modHomepage = providers.gradleProperty("mod.homepage").get()
val modIssues = providers.gradleProperty("mod.issues").get()
val modSources = providers.gradleProperty("mod.sources").get()
val minecraftVersion = providers.gradleProperty("mod.minecraftVersion").get()
val packFormat = providers.gradleProperty("mod.packFormat").get()
val luauVersion = providers.gradleProperty("luau.version").get()
val luauCommit = providers.gradleProperty("luau.commit").get()
val jniAbiVersion = providers.gradleProperty("luau.jniAbiVersion").get()

// The in-game mod id stays `luau`; the artifact name carries the suffix so the library keeps the
// plain name it publishes under.
base {
    archivesName = "${rootProject.name}-mod"
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    // The mod artifact carries the core library inside it, so the loader sees one JAR.
    implementation(project(":core"))
}

tasks.processResources {
    val properties = mapOf(
        "id" to modId,
        "name" to modName,
        "version" to version,
        "author" to modAuthor,
        "description" to modDescription,
        "logo" to modLogo,
        "license" to modLicense,
        "homepage" to modHomepage,
        "issues" to modIssues,
        "sources" to modSources,
        "minecraftVersion" to minecraftVersion,
        "packFormat" to packFormat,
    )
    inputs.properties(properties)

    filesMatching(
        listOf(
            "fabric.mod.json",
            "META-INF/mods.toml",
            "META-INF/neoforge.mods.toml",
            "pack.mcmeta",
        ),
    ) {
        expand(properties)
    }
}

/** Splits a TOML table header into its dotted key path, honouring quoted keys as single segments. */
fun tomlKeyPath(header: String): List<String> {
    val segments = mutableListOf<String>()
    val current = StringBuilder()
    var quoted = false
    for (character in header) {
        when {
            character == '"' -> quoted = !quoted
            character == '.' && !quoted -> {
                segments += current.toString().trim()
                current.clear()
            }
            else -> current.append(character)
        }
    }
    segments += current.toString().trim()
    return segments
}

val validateModMetadata by tasks.registering {
    group = "verification"
    description = "Verifies that the packaged loader metadata declares the mod id and the Minecraft dependency."

    val resourcesDirectory = tasks.processResources.map { it.destinationDir }
    inputs.dir(resourcesDirectory)

    doLast {
        val root = resourcesDirectory.get()
        val tableHeaders = Regex("""^\[\[(.+)]]$""", RegexOption.MULTILINE)
        for (metadataFile in listOf("META-INF/mods.toml", "META-INF/neoforge.mods.toml")) {
            val text = root.resolve(metadataFile).readText()
            val keyPaths = tableHeaders.findAll(text).map { tomlKeyPath(it.groupValues[1]) }.toList()
            check(keyPaths.contains(listOf("dependencies", modId))) {
                "$metadataFile must declare its dependencies as [[dependencies.$modId]]. " +
                    "A quoted header is a single literal key that loaders never look up; found $keyPaths"
            }
        }

        val fabricMetadata = root.resolve("fabric.mod.json").readText()
        val parsed = groovy.json.JsonSlurper().parseText(fabricMetadata) as Map<*, *>
        check(parsed["id"] == modId) { "fabric.mod.json must declare the mod id $modId" }
        val depends = parsed["depends"] as? Map<*, *>
        check(depends?.get("minecraft") != null) { "fabric.mod.json must declare the Minecraft dependency" }
    }
}

tasks.check {
    dependsOn(validateModMetadata)
}

val coreJar = project(":core").tasks.named<Jar>("jar")
val coreUniversalJar = project(":core").tasks.named<Jar>("universalJar")
val coreSourcesJar = project(":core").tasks.named<Jar>("sourcesJar")
val coreJavadocJar = project(":core").tasks.named<Jar>("javadocJar")
val coreVerifyUniversalJar = project(":core").tasks.named("verifyUniversalJar")

tasks.jar {
    dependsOn(coreJar)
    // The artifact merges the core JAR with this module's own resources, so an overlapping path
    // would silently end up in the archive twice and the loader would see whichever came first.
    duplicatesStrategy = DuplicatesStrategy.FAIL
    from(coreJar.flatMap { it.archiveFile }.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF")
    }
    from(sourceSets.main.get().output)

    manifest {
        attributes(
            "Implementation-Title" to modName,
            "Implementation-Version" to version,
            "Luau-Version" to luauVersion,
            "Luau-Commit" to luauCommit,
            "Luau-JNI-ABI-Version" to jniAbiVersion,
        )
    }
}

/**
 * The loader-visible artifact: the library's universal JAR, which already carries every native
 * platform, with the loader metadata of this module on top of it.
 */
val universalJar by tasks.registering(Jar::class) {
    group = "build"
    description = "Builds the release JAR with every native platform and the loader metadata."
    dependsOn(coreUniversalJar)
    archiveClassifier = "universal"
    duplicatesStrategy = DuplicatesStrategy.FAIL

    from(coreUniversalJar.flatMap { it.archiveFile }.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF")
    }
    from(sourceSets.main.get().output)

    manifest {
        attributes(
            "Implementation-Title" to modName,
            "Implementation-Version" to version,
            "Luau-Version" to luauVersion,
            "Luau-Commit" to luauCommit,
            "Luau-JNI-ABI-Version" to jniAbiVersion,
        )
    }
}

/**
 * The library's sources, repackaged under the mod's name. Nothing is generated here: the files come
 * from the core JAR, so a reader gets the sources of exactly the classes the universal JAR carries.
 * The base name and the version come from `base.archivesName` and the project version, like
 * [universalJar], so the files of one release share their prefix.
 */
val sourcesJar by tasks.registering(Jar::class) {
    group = "build"
    description = "Packages the library sources under the mod's artifact name."
    dependsOn(coreSourcesJar)
    archiveClassifier = "universal-sources"
    duplicatesStrategy = DuplicatesStrategy.FAIL

    from(coreSourcesJar.flatMap { it.archiveFile }.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF")
    }
}

/**
 * The library's documentation, repackaged under the mod's name. Javadoc is not run again: the core
 * task builds it with -Xdoclint:all -Werror, and its output is the documentation of the classes the
 * universal JAR carries.
 */
val javadocJar by tasks.registering(Jar::class) {
    group = "build"
    description = "Packages the library documentation under the mod's artifact name."
    dependsOn(coreJavadocJar)
    archiveClassifier = "universal-javadoc"
    duplicatesStrategy = DuplicatesStrategy.FAIL

    from(coreJavadocJar.flatMap { it.archiveFile }.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF")
    }
}

/**
 * The universal packaging itself is verified where it is assembled. This check covers what the mod
 * adds: the loader metadata, whose ids validateModMetadata guards.
 */
val verifyUniversalJar by tasks.registering {
    group = "verification"
    description = "Verifies that the universal JAR carries the loader metadata."
    dependsOn(universalJar, coreVerifyUniversalJar, validateModMetadata)

    val archive = universalJar.flatMap { it.archiveFile }
    inputs.file(archive)

    doLast {
        ZipFile(archive.get().asFile).use { jar ->
            for (metadata in listOf(
                "fabric.mod.json",
                "META-INF/mods.toml",
                "META-INF/neoforge.mods.toml",
                "pack.mcmeta",
                "logo.png",
            )) {
                check(jar.getEntry(metadata) != null) {
                    "Universal JAR is missing required entry: $metadata"
                }
            }
        }
    }
}

/**
 * What a release publishes, as `:writeReleaseMetadata` writes it: the release type and the changelog
 * entry of this version. Both publishing tasks read it while they run, so the values are never a
 * copy taken at configuration time.
 */
val writeReleaseMetadata = rootProject.tasks.named("writeReleaseMetadata")
val releaseMetadataDirectory = rootProject.layout.buildDirectory.dir("release")
val releaseOutputsText = providers
    .fileContents(releaseMetadataDirectory.map { it.file("outputs.properties") })
    .asText
val releaseChangelogText = providers
    .fileContents(releaseMetadataDirectory.map { it.file("changelog.md") })
    .asText

/** Reads one entry of the release metadata file at the moment the value is asked for. */
fun releaseMetadataValue(name: String) = releaseOutputsText.map { text ->
    val entries = Properties().apply { load(text.reader()) }
    checkNotNull(entries.getProperty(name)) {
        "build/release/outputs.properties does not define $name, although :writeReleaseMetadata " +
            "writes that entry."
    }
}

val releaseType = releaseMetadataValue("version_type")

/** The Minecraft versions the release supports, from `mod.minecraftVersions`. */
val minecraftVersions = providers.gradleProperty("mod.minecraftVersions").get()
    .split(',')
    .map { it.trim() }
    .filter { it.isNotEmpty() }
require(minecraftVersions.isNotEmpty()) {
    "mod.minecraftVersions in gradle.properties is empty, so there is no Minecraft version to publish."
}

/** Prints the upload request instead of sending it, for checking what a release would publish. */
val publishDebugMode = providers.gradleProperty("publishDebugMode")
    .map { it.toBoolean() }
    .orElse(false)

// The CurseForge upload parses the project id while the task is configured, so it cannot be left to
// the task itself.
val curseforgeProjectId = providers.gradleProperty("mod.curseforgeProjectId").get()

/** Fails a publishing task with a message that names the token it needs, before it uploads. */
fun Task.requireToken(variable: String) {
    val token = providers.environmentVariable(variable)
    doFirst {
        require(!token.orNull.isNullOrBlank()) {
            "$name needs an API token: set the $variable environment variable to one."
        }
    }
}

modrinth {
    // Read while the task runs, so a build that does not publish needs no token.
    token.set(providers.environmentVariable("MODRINTH_TOKEN"))
    projectId.set(providers.gradleProperty("mod.modrinthProjectId"))
    versionNumber.set(version.toString())
    versionName.set(version.toString())
    versionType.set(releaseType)
    changelog.set(releaseChangelogText)
    uploadFile.set(universalJar)
    // The attached file types are explicit, so what the API receives does not depend on the names
    // the files happen to have.
    additionalFiles {
        sourcesJar(sourcesJar)
        javadocJar(javadocJar)
    }
    gameVersions.addAll(minecraftVersions)
    loaders.addAll("fabric", "forge", "neoforge")
    // Neither Loom nor ForgeGradle is applied here, so the two lists above are the whole answer.
    detectLoaders.set(false)
    // Modrinth maps client_or_server_prefers_both to client_side=optional and server_side=optional,
    // which is what a library the dependent mod needs on either side is; client_and_server would
    // demand the library on both sides.
    environment.set("client_or_server_prefers_both")
    debugMode.set(publishDebugMode)
}

tasks.named("modrinth") {
    // The attached files go through the explicit DSL, which the plugin does not turn into task
    // dependencies, and the metadata file has to be written before the request is built. Nothing is
    // uploaded before the packaged JAR has been verified.
    dependsOn(writeReleaseMetadata, sourcesJar, javadocJar, verifyUniversalJar)
    requireToken("MODRINTH_TOKEN")
}

/**
 * The CurseForge release. The attached jars carry no versions of their own: CurseForge takes them
 * from the file they are attached to, so only the universal JAR names them.
 */
val publishCurseForge by tasks.registering(TaskPublishCurseForge::class) {
    group = "publishing"
    description = "Publishes the universal JAR and its attached jars to CurseForge."
    // Nothing is uploaded before the packaged JAR has been verified.
    dependsOn(writeReleaseMetadata, verifyUniversalJar)

    // Resolved while the task runs, so a build that does not publish needs no token.
    apiToken = providers.environmentVariable("CURSEFORGE_TOKEN")
    debugMode = publishDebugMode.get()
    // Neither Loom nor ForgeGradle is applied here, so detection would only add guesses to the
    // explicit lists below.
    disableVersionDetection()

    val artifact = upload(curseforgeProjectId, universalJar)
    // The changelog and the release type are read while the task runs, like the token.
    artifact.changelog = releaseChangelogText
    artifact.changelogType = "markdown"
    artifact.releaseType = releaseType
    artifact.addModLoader("Fabric", "Forge", "NeoForge")
    artifact.addGameVersion(*minecraftVersions.toTypedArray())
    // A library mod belongs on both sides, which CurseForge records as part of the game versions.
    artifact.addEnvironment("Client", "Server")
    // Both attached files are validated for a game version, and the API takes theirs from the file
    // they are attached to, so they carry a copy of the parent's list.
    artifact.withAdditionalFile(sourcesJar).gameVersions.addAll(artifact.gameVersions)
    artifact.withAdditionalFile(javadocJar).gameVersions.addAll(artifact.gameVersions)

    requireToken("CURSEFORGE_TOKEN")
}

// The core module resolves the prebuilt natives directory; its presence decides whether this
// module can assemble its universal JAR at all.
val prebuiltNativesAvailable = project(":core").extra["prebuiltNativesAvailable"] as Boolean
if (prebuiltNativesAvailable) {
    tasks.named("build") {
        dependsOn(universalJar)
    }
    tasks.named("check") {
        dependsOn(verifyUniversalJar)
    }
}
