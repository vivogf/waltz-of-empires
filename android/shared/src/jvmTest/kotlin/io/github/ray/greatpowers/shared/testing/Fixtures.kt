package io.github.ray.greatpowers.shared.testing

import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.model.VariantsDto
import kotlinx.serialization.json.Json
import java.io.File

/**
 * JSON fixtures written by the Go test `TestExportFixtures` (core/contract_fixtures_test.go).
 * Regenerate with `cd core && go test ./... -run TestExportFixtures -update`; never edit by hand.
 */
object Fixtures {
    private val dir: File by lazy {
        val url = Fixtures::class.java.getResource("/fixtures/version.json")
            ?: error("fixtures are missing from the jvmTest resources")
        File(url.toURI()).parentFile
    }

    fun read(fileName: String): String {
        val f = File(dir, fileName)
        require(f.isFile) { "no fixture $fileName" }
        return f.readText()
    }

    fun fileNames(): List<String> = dir.list().orEmpty().filter { it.endsWith(".json") }.sorted()
}

/** `Variants()` of the core from the fixture, in the core's order. */
fun fixtureVariants(): List<VariantDto> =
    Json { ignoreUnknownKeys = true }.decodeFromString(VariantsDto.serializer(), Fixtures.read("variants.json")).variants
