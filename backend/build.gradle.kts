import groovy.json.JsonOutput
import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.artifacts.result.UnresolvedArtifactResult
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.plugins.quality.Checkstyle
import org.gradle.api.plugins.quality.CheckstyleExtension
import org.gradle.api.plugins.quality.CheckstylePlugin
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

subprojects {
	plugins.withType<JavaPlugin> {
		apply<CheckstylePlugin>()
		extensions.configure<CheckstyleExtension> {
			toolVersion = "10.23.1"
			configFile = rootProject.file("config/checkstyle/checkstyle.xml")
			isIgnoreFailures = false
			maxWarnings = 0
		}
		tasks.withType<Checkstyle>().configureEach {
			exclude("**/jooq/**", "**/proto/**", "**/codegen/**")
			reports {
				xml.required.set(true)
				html.required.set(false)
			}
		}
		tasks.matching { it.name == "checkstyleTest" || it.name == "checkstyleJooqCodegen" }.configureEach {
			enabled = false
		}

		tasks.register("exportRuntimeLicenses") {
			group = "verification"
			description = "Exports runtimeClasspath Maven POM license metadata to build/reports/licenses/runtime-licenses.json"

			val outFile = layout.buildDirectory.file("reports/licenses/runtime-licenses.json")
			inputs.file(project.buildFile).withPathSensitivity(PathSensitivity.RELATIVE)
			inputs.file(rootProject.buildFile).withPathSensitivity(PathSensitivity.RELATIVE)
			inputs.property("runtimeCoordinates", provider {
				val runtimeConfig = configurations.findByName("runtimeClasspath")
				if (runtimeConfig == null || !runtimeConfig.isCanBeResolved) {
					return@provider emptyList<String>()
				}
				runtimeConfig.incoming.resolutionResult.allComponents
					.mapNotNull { it.id as? ModuleComponentIdentifier }
					.map { "${it.group}:${it.module}:${it.version}" }
					.distinct()
					.sorted()
			})
			outputs.file(outFile)

		doLast {
			val runtimeConfig = configurations.findByName("runtimeClasspath")
				?: error("runtimeClasspath configuration not found in ${project.name}")

			val dbf = DocumentBuilderFactory.newInstance().apply {
				setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
				setFeature("http://xml.org/sax/features/external-general-entities", false)
				setFeature("http://xml.org/sax/features/external-parameter-entities", false)
				isXIncludeAware = false
				isExpandEntityReferences = false
			}

			fun coordId(group: String, artifact: String, version: String): ModuleComponentIdentifier =
				object : ModuleComponentIdentifier {
					override fun getGroup(): String = group
					override fun getModule(): String = artifact
					override fun getVersion(): String = version
					override fun getModuleIdentifier() =
						org.gradle.api.internal.artifacts.DefaultModuleIdentifier.newId(group, artifact)
					override fun getDisplayName(): String = "$group:$artifact:$version"
				}

			fun directChildText(parent: Element, tagName: String): String? {
				val children = parent.childNodes
				for (i in 0 until children.length) {
					val node = children.item(i)
					if (node is Element && node.tagName == tagName) {
						return node.textContent?.trim()?.takeIf { it.isNotEmpty() }
					}
				}
				return null
			}

			data class ParsedPom(
				val licenses: List<Map<String, String>>,
				val parentKey: String?,
				val parentCoord: Triple<String, String, String>?,
			)

			fun parsePom(pomFile: java.io.File): ParsedPom {
				val doc = dbf.newDocumentBuilder().parse(pomFile)
				val root = doc.documentElement
				val licenses = mutableListOf<Map<String, String>>()
				var parentCoord: Triple<String, String, String>? = null
				val children = root.childNodes
				for (i in 0 until children.length) {
					val node = children.item(i)
					if (node !is Element) continue
					if (node.tagName == "licenses") {
						val licNodes = node.childNodes
						for (j in 0 until licNodes.length) {
							val licEl = licNodes.item(j)
							if (licEl is Element && licEl.tagName == "license") {
								val name = directChildText(licEl, "name") ?: ""
								val url = directChildText(licEl, "url") ?: ""
								if (name.isNotEmpty() || url.isNotEmpty()) {
									licenses.add(mapOf("name" to name, "url" to url))
								}
							}
						}
					} else if (node.tagName == "parent") {
						val pGroup = directChildText(node, "groupId")
						val pArtifact = directChildText(node, "artifactId")
						val pVersion = directChildText(node, "version")
						if (pGroup != null && pArtifact != null && pVersion != null) {
							parentCoord = Triple(pGroup, pArtifact, pVersion)
						}
					}
				}
				val parentKey = parentCoord?.let { "${it.first}:${it.second}:${it.third}" }
				return ParsedPom(licenses, parentKey, parentCoord)
			}

			val baseComponents = runtimeConfig.incoming.resolutionResult.allComponents
				.mapNotNull { it.id as? ModuleComponentIdentifier }
				.distinctBy { "${it.group}:${it.module}:${it.version}" }

			// Spring Boot's bootJar injects spring-boot-jarmode-tools into BOOT-INF/lib at packaging time;
			// include its exact version so CycloneDX container SBOM cross-checks match its real Maven POM.
			val springBootVersion = baseComponents
				.firstOrNull { it.group == "org.springframework.boot" && it.module == "spring-boot" }
				?.version
			val extraPackagingComponents = if (springBootVersion != null) {
				listOf(coordId("org.springframework.boot", "spring-boot-jarmode-tools", springBootVersion))
			} else {
				emptyList()
			}

			val components = (baseComponents + extraPackagingComponents)
				.distinctBy { "${it.group}:${it.module}:${it.version}" }
				.sortedWith(compareBy({ it.group }, { it.module }, { it.version }))

			val parsedByKey = mutableMapOf<String, ParsedPom>()

			fun batchResolve(ids: List<ModuleComponentIdentifier>) {
				if (ids.isEmpty()) return
				val result = dependencies.createArtifactResolutionQuery()
					.forComponents(ids)
					.withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java)
					.execute()
				val unresolvedErrors = mutableListOf<String>()
				for (resolved in result.resolvedComponents) {
					val id = resolved.id as? ModuleComponentIdentifier ?: continue
					val key = "${id.group}:${id.module}:${id.version}"
					if (parsedByKey.containsKey(key)) continue
					val artifacts = resolved.getArtifacts(MavenPomArtifact::class.java)
					val unresolved = artifacts.filterIsInstance<UnresolvedArtifactResult>()
					if (unresolved.isNotEmpty()) {
						val reason = unresolved.joinToString("; ") { it.failure.message ?: it.failure.javaClass.simpleName }
						unresolvedErrors.add("$key ($reason)")
						continue
					}
					val pomFile = artifacts
						.filterIsInstance<ResolvedArtifactResult>()
						.firstOrNull()
						?.file
					if (pomFile != null) {
						parsedByKey[key] = parsePom(pomFile)
					} else {
						unresolvedErrors.add("$key (missing Maven POM artifact)")
					}
				}
				if (unresolvedErrors.isNotEmpty()) {
					throw GradleException(
						"Failed to resolve Maven POM license metadata for ${unresolvedErrors.size} component(s) in ${project.name}: " +
							unresolvedErrors.joinToString(", ")
					)
				}
			}

			// Batch-fetch direct POMs, then walk parent POMs in breadth-first batches (max depth 8)
			batchResolve(components)
			for (depth in 0 until 8) {
				val missingParents = parsedByKey.values
					.asSequence()
					.filter { it.licenses.isEmpty() && it.parentKey != null && !parsedByKey.containsKey(it.parentKey) }
					.mapNotNull { it.parentCoord }
					.distinct()
					.map { (g, a, v) -> coordId(g, a, v) }
					.toList()
				if (missingParents.isEmpty()) break
				batchResolve(missingParents)
			}

			fun effectiveLicenses(startKey: String): List<Map<String, String>> {
				var curKey: String? = startKey
				var depth = 0
				while (curKey != null && depth <= 8) {
					val parsed = parsedByKey[curKey] ?: return emptyList()
					if (parsed.licenses.isNotEmpty()) return parsed.licenses
					curKey = parsed.parentKey
					depth += 1
				}
				return emptyList()
			}

			val entries = components.map { id ->
				val key = "${id.group}:${id.module}:${id.version}"
				mapOf(
					"name" to "${id.group}:${id.module}",
					"version" to id.version,
					"purl" to "pkg:maven/${id.group}/${id.module}@${id.version}",
					"scope" to "runtime",
					"licenses" to effectiveLicenses(key),
				)
			}

			val payload = mapOf(
				"schemaVersion" to "1.0",
				"ecosystem" to "maven",
				"project" to project.name,
				"componentCount" to entries.size,
				"components" to entries,
			)

			val target = outFile.get().asFile
			target.parentFile.mkdirs()
			target.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(payload)) + "\n", Charsets.UTF_8)
			logger.lifecycle("[exportRuntimeLicenses] ${project.name}: wrote ${entries.size} runtime components -> ${target.relativeTo(rootDir)}")
		}
	}
	}
}
