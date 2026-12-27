import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.gradle.api.file.FileSystemOperations
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    android {
        namespace = "io.github.ray.greatpowers.shared"
        compileSdk = 37
        minSdk = 24
        // Compose resources (strings, fonts, map assets) need Android resources in this module.
        androidResources { enable = true }
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.composeRuntime)
            api(libs.composeFoundation)
            api(libs.composeUi)
            api(libs.composeMaterial3)
            api(libs.composeComponentsResources)
            api(libs.kotlinxSerializationJson)
            api(libs.kotlinxCoroutinesCore)
        }
        // The benchmark module (com.android.test) has no JVM tests; its pure geometry is tested here.
        jvmTest { kotlin.srcDir("../benchmark/src/geometry/kotlin") }
        jvmTest.dependencies {
            implementation(libs.kotlinTest)
            implementation(libs.kotlinTestJunit)
            implementation(libs.kotlinxCoroutinesTest)
            implementation(libs.kotlinxCoroutinesSwing)
            implementation(libs.composeUiTestJunit4)
            implementation(compose.desktop.currentOs)
        }
    }
}

// Compose resolves ordinary strings using the UI locale. Generate two unqualified arrays
// from the same translations so the board can select a language independently.
abstract class PrepareBoardResources : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun prepare() {
        files.sync {
            from(source)
            into(output)
        }

        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val document = parser.newDocument()
        val resources = document.createElement("resources")
        document.appendChild(resources)

        for ((language, directory) in listOf("en" to "values", "ru" to "values-ru")) {
            val array = document.createElement("string-array").apply {
                setAttribute("name", "board_names_$language")
            }
            resources.appendChild(array)
            for (file in listOf("strings.xml", "regions.xml")) {
                val strings = parser.parse(source.file("$directory/$file").get().asFile)
                    .getElementsByTagName("string")
                for (index in 0 until strings.length) {
                    val string = strings.item(index) as org.w3c.dom.Element
                    val name = string.getAttribute("name")
                    if (name.startsWith("prov_") || name.startsWith("region_")) {
                        array.appendChild(document.createElement("item").apply { textContent = name })
                        array.appendChild(document.createElement("item").apply { textContent = string.textContent })
                    }
                }
            }
        }
        val destination = output.file("values/board_names.xml").get().asFile
        TransformerFactory.newInstance().newTransformer().transform(DOMSource(document), StreamResult(destination))
    }
}

val prepareBoardResources by tasks.registering(PrepareBoardResources::class) {
    source.set(layout.projectDirectory.dir("src/commonMain/composeResources"))
    output.set(layout.buildDirectory.dir("generated/boardComposeResources"))
}

compose.resources {
    customDirectory("commonMain", prepareBoardResources.flatMap { it.output })
    packageOfResClass = "io.github.ray.greatpowers.shared.resources"
    publicResClass = true
}

// The Compose UI tests capture full-screen frames through Skiko. One long-lived 512 MB worker
// dies under that load (an EOFException, or a SIGSEGV in a Skiko font finalizer on the Reference
// Cleaner thread). A roomier heap and a fresh worker every 20 classes keep the native state small.
tasks.withType<Test>().configureEach {
    maxHeapSize = "2g"
    setForkEvery(20)
}
