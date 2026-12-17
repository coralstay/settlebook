pluginManagement {
	repositories {
		maven {
			name = "GoogleMavenCentralMirror"
			url = uri("https://maven-central.storage-download.googleapis.com/maven2")
		}
		gradlePluginPortal()
		mavenCentral()
	}
}

rootProject.name = "settlebook"

include(
	"settlebook-api",
	"external-simulator"
)
