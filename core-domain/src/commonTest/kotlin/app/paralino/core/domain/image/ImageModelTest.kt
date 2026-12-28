package app.paralino.core.domain.image

import app.paralino.core.models.base.ImageFileData
import app.paralino.core.models.base.ImageModel
import app.paralino.core.models.base.ImageType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageModelTest {
    @Test
    fun fileModelCarriesKeyAndPathSeparately() {
        val model = ImageModel.file(ImageFileData(v = 1, key = "secret-image-key"))
        assertEquals(ImageType.fileWithKey, model.getImageType())
        assertEquals("secret-image-key", model.getFileData()?.key)
        assertEquals(1, model.getFileData()?.v)
        assertNull(model.path)

        val withPath = model.withPath("groups/abc123")
        assertEquals("groups/abc123", withPath.path)
        assertEquals(model.image, withPath.image)
        // path is not serialized into the encrypted model string
        assertEquals(model, ImageModel(withPath.image))
        assertNull(model.withPath("groups/x").withPath(null).path)
    }

    @Test
    fun imagePathOnlyAcceptsSafeBucketFilePairs() {
        assertEquals(ImagePath("groups", "file-1"), ImagePath.parse("groups/file-1"))
        assertNotNull(ImagePath.parse("profiles/abc_123.png"))
        listOf(null, "", "groups", "groups/", "/file", "groups/a/b", "groups/..", "../file", "groups/.", "groups/a b").forEach {
            assertNull(ImagePath.parse(it), "should reject $it")
        }
        assertEquals("groups/file-1", ImagePath("groups", "file-1").value)
        assertTrue(ImageType.fileWithKey.createModel("x").startsWith("fileWithKey:"))
        assertFalse(ImageModel.emoji("x").getImageType() == ImageType.fileWithKey)
    }

    @Test
    fun imageTypeEmptyIsInvalid() {
        assertNull(ImageModel("").takeIfValid())
        assertNull(ImageModel.file(ImageFileData(1, "k")).getImageValue(ImageType.emoji))
    }
}
