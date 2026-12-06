package app.stickersearch.index

import app.stickersearch.data.StickerEntity
import app.stickersearch.data.StickerStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A sticker that already has its description must never fall back into the "Not described" queue
 * when its file goes missing and comes back, or when its previews are redone.
 */
class DescribedStatusTest {
    private fun sticker(description: String?) = StickerEntity(
        sha256 = "x", format = "WEBP_STATIC", isAnimated = false, frameCount = 1, width = 512, height = 512,
        sizeBytes = 1, status = StickerStatus.MISSING, createdAt = 0, updatedAt = 0, description = description,
    )

    @Test fun describedStickerStaysDescribed() = assertEquals(StickerStatus.INDEXED, readyStatus(sticker("a cat waving")))

    @Test fun newStickerWaitsForTheAi() = assertEquals(StickerStatus.PENDING, readyStatus(sticker(null)))

    private val dao = listOf("src/main", "app/src/main").map { File(it, "java/app/stickersearch/data/Dao.kt") }
        .first { it.exists() }.readText().replace(Regex("\\s+"), " ")

    @Test fun returningStickerKeepsItsDescribedStatus() = assertTrue(dao.contains(
        "UPDATE stickers SET status = CASE WHEN description IS NOT NULL THEN 'INDEXED' ELSE 'PENDING' END"))

    @Test fun repairQueryOnlyTouchesDescribedPending() = assertTrue(dao.contains(
        "SET status = 'INDEXED', status_error = NULL WHERE status = 'PENDING' AND description IS NOT NULL"))
}
