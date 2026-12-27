plugins {
    id("fabric-loom") version "1.14-SNAPSHOT"
}

version = "1.4.0"
group = "ir.taha.tpaescape"

base {
    archivesName = "tpa-escape-addon"
}

repositories {
    maven {
        name = "Fabric"
        url = uri("https://maven.fabricmc.net/")
    }
    maven {
        name = "meteor-maven"
        url = uri("https://maven.meteordev.org/releases")
    }
    maven {
        name = "meteor-maven-snapshots"
        url = uri("https://maven.meteordev.org/snapshots")
    }
    mavenCentral()
}

dependencies {
    // Minecraft 1.21.11 + Yarn (same toolchain as the Meteor Client 1.21.11 build)
    minecraft("com.mojang:minecraft:1.21.11")
    mappings("net.fabricmc:yarn:1.21.11+build.3:v2")
    modImplementation("net.fabricmc:fabric-loader:0.18.2")

    // Fabric API (ClientSendMessageEvents, ClientLifecycleEvents) - matches the jar the user already has in mods/
    modImplementation("net.fabricmc.fabric-api:fabric-api:0.140.2+1.21.11")

    // Meteor Client 1.21.11 build 86 (the only snapshot in maven-meteordev: 1.21.11-20260810.140237-86).
    // CI downloads the official meteor-client-1.21.11-86.jar from meteorclient.com and compares every entry (CRC/size)
    // with this resolved jar -> .ci-logs/meteor-official-compare.txt
    modImplementation("meteordevelopment:meteor-client:1.21.11-SNAPSHOT")
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

tasks {
    processResources {
        val propertyMap = mapOf(
            "version" to project.version,
            "mc_version" to "1.21.11"
        )

        inputs.properties(propertyMap)
        filteringCharset = "UTF-8"

        filesMatching("fabric.mod.json") {
            expand(propertyMap)
        }
    }

    withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.release = 21
        options.compilerArgs.add("-Xlint:deprecation")
        options.compilerArgs.add("-Xlint:unchecked")
    }
}
