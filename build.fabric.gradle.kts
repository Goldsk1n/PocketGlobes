// Fabric node (versions/26.3-fabric): Fabric Loom through loom-back-compat (plain Loom on 26.x, which is unobfuscated).
// Loader-free code is in common/; the Fabric layer in fabric/.
plugins {
	id("dev.kikugie.loom-back-compat")
}

fun prop(name: String) = property(name).toString()
fun flag(name: String) = providers.gradleProperty(name).getOrElse("false").toBoolean()

version = prop("mod.version")
group = prop("mod.group")
// Jars named as the other GoldskinMC mods: pocketglobes-fabric-26.3-0.0.1.jar
base.archivesName = "${prop("mod.id")}-fabric-${sc.current.version}"
java.toolchain.languageVersion = JavaLanguageVersion.of(prop("java").toInt())

// Dev-only mods for compatibility checks (Modrinth Maven), never shipped: -P<switch>=true
val devMods: Map<String, List<String>> = mapOf(
	"dev_sodium" to listOf("maven.modrinth:sodium:B2hHu7Uv"),
	"dev_iris" to listOf("maven.modrinth:sodium:bAZQdGpg", "maven.modrinth:iris:vTN4NRGW"),
	"dev_spark" to listOf("maven.modrinth:spark:e3hsPc1o"),
	// Create Fly 26.3-6.0.9-3, the Fabric port of Create (the only Create on 26.3): Create machines in rooms
	"dev_create" to listOf("maven.modrinth:create-fly:uVANN3XY")
)


// -Pdev_compat=true: the most downloaded mods with 26.3 builds that touch drawing, entities, chunks, sound or maps, with the
// libraries they need (Modrinth, newest 26.3 builds, Dec 18). Iris loads with shaders off. -Pdev_compat_skip=a,b leaves
// some out, to find which one a problem comes from. Dev only, never shipped.
val compatMods: Map<String, String> = mapOf(
	"sodium" to "WpLMZKBh",
	"iris" to "fvZhQOqk",
	"entityculling" to "GhNW7PQ9",
	"moreculling" to "loquqFkT",
	"cloth-config" to "vlfDgGDj",
	"immediatelyfast" to "T5V2fmpY",
	"sodium-extra" to "x7dhlTg5",
	"reeses-sodium-options" to "4J9doNaF",
	"continuity" to "Jt2sCWTQ",
	"entitytexturefeatures" to "sDdsuQIE",
	"entity-model-features" to "GVxY2L5M",
	"3dskinlayers" to "Dt9uLOmM",
	"not-enough-animations" to "U91Zwupb",
	"lithium" to "W9og9eYF",
	"ferrite-core" to "d5ddUdiB",
	"dynamic-fps" to "czyFT0J7",
	"sound-physics-remastered" to "JETFdFk8",
	"simple-voice-chat" to "6mgv79ZZ",
	"xaeros-minimap" to "nlWMQvIZ",
	"xaeros-world-map" to "WcnIWnOg",
	"jade" to "71CTWqdE",
	"jei" to "E9rh5OqA",
	"mezzconfig" to "yWXOshhC",
	"modmenu" to "l3vdx2pJ",
	"placeholder-api" to "lXytLqWj",
	"lambdynamiclights" to "psn1Sf1S",
	"distanthorizons" to "IhoXrCRh"
)
val compatSkip = (findProperty("dev_compat_skip") as String?).orEmpty().split(",").map { it.trim() }.toSet()

repositories {
	maven("https://api.modrinth.com/maven") { name = "Modrinth"; content { includeGroup("maven.modrinth") } }
}

sourceSets.main {
	java { exclude("com/goldskinmc/pocketglobes/neoforge/**") }
	resources { exclude("META-INF/neoforge.mods.toml") }
}

dependencies {
	minecraft("com.mojang:minecraft:${prop("deps.minecraft")}")
	modImplementation("net.fabricmc:fabric-loader:${prop("deps.fabric_loader")}")
	// Compiled against the oldest Fabric API players may run, run on the newest
	modCompileOnly("net.fabricmc.fabric-api:fabric-api:${prop("deps.fabric_api_floor")}")
	modRuntimeOnly("net.fabricmc.fabric-api:fabric-api:${prop("deps.fabric_api")}")
	// Dev-only mods, never shipped
	devMods.forEach { (switch, coords) -> if (flag(switch)) coords.forEach { modRuntimeOnly(it) { isTransitive = false } } }
	if (flag("dev_compat")) compatMods.forEach { (slug, id) -> if (slug !in compatSkip) modRuntimeOnly("maven.modrinth:$slug:$id") { isTransitive = false } }

	testImplementation(platform("org.junit:junit-bom:5.11.4"))
	testImplementation("org.junit.jupiter:junit-jupiter")
	testImplementation("com.tngtech.archunit:archunit:1.5.1")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }

loom.runs.named("server") { runDir("run-server") }
// A headless server that loads the mod's data and exits (no EULA, no client): ./gradlew :26.3-fabric:runGametest
loom.runs.create("gametest") {
	server()
	runDir("run-gametest")
	property("fabric-api.gametest", "true")
	property("fabric-api.gametest.report-file", "${project.layout.buildDirectory.get()}/gametest/report.xml")
}
// -Pwindow=WxH sets the dev client's window (mod page shots at 1920x1080)
val devWindow = (findProperty("window") as String? ?: "1280x720").split("x")
loom.runs.named("client") { programArgs("--width", devWindow[0], "--height", devWindow[1]) }

tasks.processResources {
	val props = mapOf(
		"mod_id" to prop("mod.id"), "mod_name" to prop("mod.name"), "mod_version" to version.toString(),
		"mod_license" to prop("mod.license"), "minecraft_range" to prop("deps.minecraft_range"),
		"fabric_loader" to prop("deps.fabric_loader_floor"), "fabric_api" to prop("deps.fabric_api_floor"), "java" to prop("java")
	)
	inputs.properties(props)
	filesMatching("fabric.mod.json") { expand(props) }
	// G14: -Pdev_without_mod=true leaves the mod's metadata out, so Fabric does not load it (as if the jar were removed)
	if (flag("dev_without_mod")) exclude("fabric.mod.json")
	dependsOn("stonecutterGenerate")
}

tasks.withType<JavaCompile>().configureEach {
	options.encoding = "UTF-8"
	options.release = prop("java").toInt()
}

// Both licences travel inside every jar: MIT for the code, All Rights Reserved for the art
tasks.named<Jar>("jar") {
	from(rootProject.file("LICENSE")) { rename { "LICENSE_pocketglobes" } }
	from(rootProject.file("LICENSE-ART")) { rename { "LICENSE-ART_pocketglobes" } }
}

// Private dev additions, kept outside this repository: pocketglobes_dev_extras=<folder> in ~/.gradle/gradle.properties
// (release jars are built with -Ppocketglobes_dev_extras= , as this repository builds without them)
if (!flag("dev_without_mod")) providers.gradleProperty("pocketglobes_dev_extras").orNull?.takeIf { it.isNotBlank() }?.let { apply(from = "$it/dev-extras-fabric.gradle") }
