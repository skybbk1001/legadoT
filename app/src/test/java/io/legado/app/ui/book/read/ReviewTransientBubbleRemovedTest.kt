package io.legado.app.ui.book.read

import io.legado.app.ProjectSources
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewTransientBubbleRemovedTest {

    @Test
    fun readBookActivityRemovesTransientBubbleButKeepsMenuReview() {
        val kt = ProjectSources.app("src/main/java/io/legado/app/ui/book/read/ReadBookActivity.kt")

        assertFalse("ReadBookActivity should not sync transient review bubble", kt.contains("syncTransientReviewBubble"))
        assertFalse("ReadBookActivity should not show transient review column", kt.contains("showTransientReviewColumn"))
        assertFalse("ReadBookActivity should not clear transient review column", kt.contains("clearTransientReviewColumn"))
        assertFalse("ReadBookActivity should not define TRANSIENT_REVIEW_LINGER_MS", kt.contains("TRANSIENT_REVIEW_LINGER_MS"))

        assertTrue("ReadBookActivity should keep menu_review entry", kt.contains("R.id.menu_review"))
        assertTrue("ReadBookActivity should keep selectedReviewTarget lookup", kt.contains("selectedReviewTarget()"))
    }

    @Test
    fun chapterProviderRemovesTransientStateAndRequiresPositiveCount() {
        val kt = ProjectSources.app("src/main/java/io/legado/app/ui/book/read/page/provider/ChapterProvider.kt")

        assertFalse("ChapterProvider should not keep transientReview field", kt.contains("transientReview"))
        assertFalse("ChapterProvider should not define showTransientReviewColumn", kt.contains("showTransientReviewColumn"))
        assertFalse("ChapterProvider should not define clearTransientReviewColumn", kt.contains("clearTransientReviewColumn"))
        assertFalse("ChapterProvider should not define resolveReviewCount", kt.contains("resolveReviewCount"))

        assertTrue(
            "ChapterProvider.refreshReviewColumns should require positive count",
            kt.contains("if (count > 0 && line.isParagraphEnd)")
        )
    }

    @Test
    fun textChapterLayoutRequiresPositiveReviewCount() {
        val kt = ProjectSources.app("src/main/java/io/legado/app/ui/book/read/page/provider/TextChapterLayout.kt")

        assertFalse("TextChapterLayout should not mention count == -1", kt.contains("count == -1"))
        assertTrue(
            "TextChapterLayout.updateReviewCount should ignore non-positive counts",
            kt.contains("if (count <= 0) return")
        )
    }

    @Test
    fun reviewColumnGuardsTouchAndDrawAgainstNonPositiveCount() {
        val kt = ProjectSources.app("src/main/java/io/legado/app/ui/book/read/page/entities/column/ReviewColumn.kt")

        assertTrue(
            "ReviewColumn.isTouch should return false when count <= 0",
            kt.contains("if (count <= 0) return false")
        )
        assertTrue(
            "ReviewColumn.drawToCanvas should return early when count <= 0",
            kt.contains("if (count <= 0) return")
        )
    }
}
