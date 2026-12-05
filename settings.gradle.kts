// One source tree for Minecraft 26.3 on Fabric and NeoForge with Stonecutter, set up as paintworks-mod/ builds Enchanting
// Table Styles (which follows rotgruengelb's stonecutter-mod-template, MIT). Each node is versions/<minecraft>-<loader>,
// built by build.<loader>.gradle.kts.
pluginManagement {
	repositories {
		mavenCentral()
		gradlePluginPortal()
		maven("https://maven.fabricmc.net/") { name = "Fabric" }
		maven("https://maven.neoforged.net/releases/") { name = "NeoForged" }
		maven("https://maven.kikugie.dev/releases") { name = "KikuGie Releases" }
		maven("https://maven.kikugie.dev/snapshots") { name = "KikuGie Snapshots" }
	}
}

plugins {
	id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
	id("dev.kikugie.stonecutter") version "0.10"
	id("dev.kikugie.loom-back-compat") version "0.4.3"
}

stonecutter {
	create(rootProject) {
		fun node(minecraft: String, vararg loaders: String) =
			loaders.forEach { version("$minecraft-$it", minecraft).buildscript = "build.$it.gradle.kts" }

		// Fabric first (the vanilla+ audience on 26.x is mostly Fabric)
		node("26.3", "fabric", "neoforge")
		vcsVersion = "26.3-fabric"
	}
}

rootProject.name = "pocketglobes"
