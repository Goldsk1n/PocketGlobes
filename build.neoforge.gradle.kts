// NeoForge node (versions/26.3-neoforge): ModDevGradle. Loader-free code is in common/; the NeoForge layer in neoforge/.
plugins {
	`java-library`
	id("net.neoforged.moddev")
}

fun prop(name: String) = property(name).toString()
fun flag(name: String) = providers.gradleProperty(name).getOrElse("false").toBoolean()

version = prop("mod.version")
group = prop("mod.group")
// Jars named as the other GoldskinMC mods: pocketglobes-neoforge-26.3-1.0.0.jar
base.archivesName = "${prop("mod.id")}-neoforge-${sc.current.version}"
java.toolchain.languageVersion = JavaLanguageVersion.of(prop("java").toInt())

// Dev-only mods for compatibility checks (Modrinth Maven), never shipped: -P<switch>=true
val devMods: Map<String, List<String>> = mapOf(
	"dev_sodium" to listOf("maven.modrinth:sodium:aaSiDxYR"),
	// Iris 1.11.7 (the newest for NeoForge 26.3) asks for Sodium 0.9.2, which crashes on NeoForge 26.3.0.118, and Sodium
	// 0.9.4 refuses Iris below 1.12.1: no working pair yet (Nov 30)
	"dev_iris" to listOf("maven.modrinth:sodium:VHtnT9Q4", "maven.modrinth:iris:Ag5S66CF"),
	"dev_spark" to listOf("maven.modrinth:spark:HwHxykP9")
)

repositories {
	mavenCentral()
	exclusiveContent {
		forRepository { maven("https://api.modrinth.com/maven") }
		filter { includeGroup("maven.modrinth") }
	}
}

sourceSets.main {
	java { exclude("com/goldskinmc/pocketglobes/fabric/**") }
	resources { exclude("fabric.mod.json") }
}

// -Pdev_without_mod=true runs the game from an empty source set with no mod registered, as if the jar were removed
val bare = sourceSets.create("bare")

neoForge {
	version = prop("deps.neoforge")
	runs {
		register("client") {
			client()
			jvmArgument("-Xmx4G")
			programArguments.addAll("--width", "1280", "--height", "720")
		}
		register("server") {
			server()
			programArgument("--nogui")
		}
		configureEach {
			if (flag("dev_without_mod")) sourceSet = bare
			gameDirectory = file(if (name == "server") "run-server" else "run")
			logLevel = org.slf4j.event.Level.INFO
		}
	}
	if (!flag("dev_without_mod")) mods {
		register(prop("mod.id")) { sourceSet(sourceSets.main.get()) }
	}
}

neoForge.addModdingDependenciesTo(bare)

dependencies {
	devMods.forEach { (switch, coords) -> if (flag(switch)) coords.forEach { runtimeOnly(it) { isTransitive = false } } }
	testImplementation(platform("org.junit:junit-bom:5.11.4"))
	testImplementation("org.junit.jupiter:junit-jupiter")
	testImplementation("com.tngtech.archunit:archunit:1.5.1")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }

tasks.processResources {
	val props = mapOf(
		"mod_id" to prop("mod.id"), "mod_name" to prop("mod.name"), "mod_version" to version.toString(),
		"mod_license" to prop("mod.license"), "minecraft_range" to prop("deps.minecraft_range"),
		"neoforge_range" to prop("deps.neoforge_range")
	)
	inputs.properties(props)
	filesMatching("META-INF/neoforge.mods.toml") { expand(props) }
	dependsOn("stonecutterGenerate")
}

tasks.withType<JavaCompile>().configureEach {
	options.encoding = "UTF-8"
	options.release = prop("java").toInt()
}

tasks.named("createMinecraftArtifacts") { dependsOn("stonecutterGenerate") }

// Both licences travel inside every jar: MIT for the code, All Rights Reserved for the art
tasks.named<Jar>("jar") {
	from(rootProject.file("LICENSE")) { rename { "LICENSE_pocketglobes" } }
	from(rootProject.file("LICENSE-ART")) { rename { "LICENSE-ART_pocketglobes" } }
}

// Private dev additions, kept outside this repository: pocketglobes_dev_extras=<folder> in ~/.gradle/gradle.properties
// (release jars are built with -Ppocketglobes_dev_extras= , as this repository builds without them)
if (!flag("dev_without_mod")) providers.gradleProperty("pocketglobes_dev_extras").orNull?.takeIf { it.isNotBlank() }?.let { apply(from = "$it/dev-extras-neoforge.gradle") }
