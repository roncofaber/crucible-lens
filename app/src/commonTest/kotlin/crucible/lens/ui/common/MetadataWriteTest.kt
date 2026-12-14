package crucible.lens.ui.common

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MetadataWriteTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun nestedKeyRemovalOverwritesBecausePatchMergesNestedObjects() {
        val edited = json("""{"stage":{"x":1},"note":"a"}""")
        val write = diffMetadataWrite(json("""{"stage":{"x":1,"y":2},"note":"a"}"""), edited)
        assertEquals(edited, assertIs<MetadataWrite.Replace>(write).full)
    }

    @Test
    fun nestedAdditionPatchesOnlyChangedTopLevelKey() {
        val write = diffMetadataWrite(json("""{"stage":{"x":1},"note":"a"}"""), json("""{"stage":{"x":1,"y":2},"note":"a"}"""))
        assertEquals(json("""{"stage":{"x":1,"y":2}}"""), assertIs<MetadataWrite.Merge>(write).updates)
    }
}
