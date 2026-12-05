// The Stonecutter controller: plugins every node may apply, the active node, and the loader constants code can test with
// //? if neoforge { ... //?}
plugins {
	id("net.neoforged.moddev") version "2.0.148" apply false
}

stonecutter active "26.3-fabric"

stonecutter parameters {
	constants.match(current.project.substringAfterLast('-'), "fabric", "neoforge")
}
