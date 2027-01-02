package io.legado.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceFloatingCapsulePolicyTest {

    @Test
    fun shouldShowRequiresUserEnablePermissionAndRelevantService() {
        fun show(
            feature: Boolean,
            permission: Boolean,
            mcp: Boolean,
            auto: Boolean,
            readAloud: Boolean = false,
            audioPlay: Boolean = false
        ) =
            ServiceFloatingCapsulePolicy.shouldShow(
                ServiceFloatingCapsulePolicy.State(feature, permission, mcp, auto, readAloud, audioPlay)
            )

        assertFalse("未开启功能", show(false, true, true, true))
        assertFalse("缺少悬浮窗权限", show(true, false, true, true))
        assertFalse("MCP/AutoTask 全停", show(true, true, false, false))
        assertTrue("仅 MCP 运行", show(true, true, true, false))
        assertTrue("仅 AutoTask 启用", show(true, true, false, true))
        assertTrue("仅朗读运行", show(true, true, false, false, readAloud = true))
        assertTrue("仅听书运行", show(true, true, false, false, audioPlay = true))
        assertTrue("朗读和听书组合", show(true, true, false, false, true, true))
        assertTrue("MCP 与 AutoTask 同时启用", show(true, true, true, true))

        // 穷举 6 维状态矩阵，防止未来分支破坏可见性逻辑。
        for (feature in listOf(false, true)) for (permission in listOf(false, true)) {
            for (mcp in listOf(false, true)) for (auto in listOf(false, true)) {
                for (readAloud in listOf(false, true)) for (audioPlay in listOf(false, true)) {
                    assertEquals(
                        "feature=$feature permission=$permission mcp=$mcp auto=$auto read=$readAloud audio=$audioPlay",
                        feature && permission && (mcp || auto || readAloud || audioPlay),
                        show(feature, permission, mcp, auto, readAloud, audioPlay)
                    )
                }
            }
        }
    }

    @Test
    fun copyableMcpUrlOnlyAcceptsValidHttpOrHttpsAbsoluteAddress() {
        listOf(
            "http://127.0.0.1:1122/mcp",
            "https://example.com/mcp",
            "HTTP://localhost:8080/mcp",
            "  https://example.com:443/path?q=1#x  "
        ).forEach { assertTrue(it, ServiceFloatingCapsulePolicy.isCopyableMcpUrl(it)) }

        listOf<String?>(
            null, "", "   ", "example.com", "/mcp", "ftp://example.com/a",
            "javascript:alert(1)", "http://", "http:///path", "https://user:pass@example.com/mcp",
            "https://example.com:99999/mcp", "://broken"
        ).forEach { assertFalse("$it", ServiceFloatingCapsulePolicy.isCopyableMcpUrl(it)) }
    }

    @Test
    fun capsuleLabelCoversMcpAndAutoTaskStates() {
        assertEquals("", ServiceFloatingCapsulePolicy.formatCapsuleLabel(false, 1122, false, false, "10:30"))
        assertEquals("MCP :1122", ServiceFloatingCapsulePolicy.formatCapsuleLabel(true, 1122, false, false, null))
        assertEquals("MCP 运行中", ServiceFloatingCapsulePolicy.formatCapsuleLabel(true, null, false, false, null))
        assertEquals("MCP 运行中", ServiceFloatingCapsulePolicy.formatCapsuleLabel(true, 0, false, false, null))
        assertEquals("自动任务已启用", ServiceFloatingCapsulePolicy.formatCapsuleLabel(false, null, true, false, null))
        assertEquals("自动任务 10:30", ServiceFloatingCapsulePolicy.formatCapsuleLabel(false, null, true, false, " 10:30 "))
        assertEquals("自动任务运行中", ServiceFloatingCapsulePolicy.formatCapsuleLabel(false, null, true, true, "10:30"))
        assertEquals("MCP :1122 · 自动任务运行中", ServiceFloatingCapsulePolicy.formatCapsuleLabel(true, 1122, true, true, "10:30"))
        assertEquals("▶ 朗读", ServiceFloatingCapsulePolicy.formatCapsuleLabel(false, null, false, false, null, true, true))
        assertEquals("⏸ 朗读", ServiceFloatingCapsulePolicy.formatCapsuleLabel(false, null, false, false, null, true, false))
        assertEquals("▶ 听书", ServiceFloatingCapsulePolicy.formatCapsuleLabel(false, null, false, false, null, false, false, true, true))
        assertEquals("⏸ 听书", ServiceFloatingCapsulePolicy.formatCapsuleLabel(false, null, false, false, null, false, false, true, false))
        assertEquals("▶ 朗读 · MCP :1122", ServiceFloatingCapsulePolicy.formatCapsuleLabel(true, 1122, false, false, null, true, true))
        assertEquals("▶ 朗读 +2", ServiceFloatingCapsulePolicy.formatCapsuleLabel(true, 1122, true, false, "10:30", true, true))
        assertEquals("▶ 朗读 +3", ServiceFloatingCapsulePolicy.formatCapsuleLabel(true, 1122, true, true, "10:30", true, true, true, true))
    }

    @Test
    fun mediaSubtitleAndCountdownAreCompactAndStable() {
        assertEquals("10分钟后停", ServiceFloatingCapsulePolicy.formatCountdownLabel(10, 3))
        assertEquals("剩3章后停", ServiceFloatingCapsulePolicy.formatCountdownLabel(0, 3))
        assertEquals(null, ServiceFloatingCapsulePolicy.formatCountdownLabel(0, 0))
        assertEquals(
            "书名 · 第一章 · 10分钟后停",
            ServiceFloatingCapsulePolicy.formatMediaSubtitle(" 书名 ", " 第一章 ", "10分钟后停")
        )
        val long = ServiceFloatingCapsulePolicy.formatMediaSubtitle(
            "123456789012345678901234",
            "123456789012345678901234567890",
            "12345678901234567890"
        )
        assertTrue(long.contains("…"))
        assertTrue(long.length <= 18 + 22 + 12 + 6)
    }

    @Test
    fun clampKeepsCapsuleFullyInsideSafeArea() {
        assertEquals(
            ServiceFloatingCapsulePolicy.Position(10f, 20f),
            ServiceFloatingCapsulePolicy.clampPosition(-50f, -50f, 100f, 40f, 10f, 20f, 310f, 220f)
        )
        assertEquals(
            ServiceFloatingCapsulePolicy.Position(210f, 180f),
            ServiceFloatingCapsulePolicy.clampPosition(999f, 999f, 100f, 40f, 10f, 20f, 310f, 220f)
        )
    }

    @Test
    fun narrowSafeAreaFallsBackToSafeOrigin() {
        assertEquals(
            ServiceFloatingCapsulePolicy.Position(8f, 12f),
            ServiceFloatingCapsulePolicy.clampPosition(90f, 90f, 200f, 100f, 8f, 12f, 100f, 80f)
        )
        assertEquals(
            ServiceFloatingCapsulePolicy.RatioPosition(0f, 0f),
            ServiceFloatingCapsulePolicy.ratioFromPosition(90f, 90f, 200f, 100f, 8f, 12f, 100f, 80f)
        )
    }

    @Test
    fun dockChoosesNearestHorizontalEdgeAndKeepsVerticalClamp() {
        assertEquals(
            ServiceFloatingCapsulePolicy.Position(10f, 100f),
            ServiceFloatingCapsulePolicy.dockToEdge(70f, 100f, 100f, 40f, 10f, 20f, 310f, 220f)
        )
        assertEquals(
            ServiceFloatingCapsulePolicy.Position(210f, 180f),
            ServiceFloatingCapsulePolicy.dockToEdge(180f, 999f, 100f, 40f, 10f, 20f, 310f, 220f)
        )
    }

    @Test
    fun ratioSurvivesRotationAndMapsIntoNewSafeArea() {
        val ratio = ServiceFloatingCapsulePolicy.ratioFromPosition(
            x = 180f, y = 300f,
            capsuleWidth = 100f, capsuleHeight = 50f,
            safeLeft = 20f, safeTop = 30f, safeRight = 420f, safeBottom = 730f
        )
        assertEquals(160f / 300f, ratio.xRatio, 0.0001f)
        assertEquals(270f / 650f, ratio.yRatio, 0.0001f)

        val rotated = ServiceFloatingCapsulePolicy.positionFromRatio(
            ratio.xRatio, ratio.yRatio,
            capsuleWidth = 100f, capsuleHeight = 50f,
            safeLeft = 10f, safeTop = 20f, safeRight = 810f, safeBottom = 420f
        )
        assertEquals(10f + 700f * ratio.xRatio, rotated.x, 0.0001f)
        assertEquals(20f + 350f * ratio.yRatio, rotated.y, 0.0001f)
        assertTrue(rotated.x >= 10f && rotated.x + 100f <= 810f)
        assertTrue(rotated.y >= 20f && rotated.y + 50f <= 420f)
    }

    @Test
    fun ratioAndPositionClampOutOfRangeInputs() {
        assertEquals(
            ServiceFloatingCapsulePolicy.Position(10f, 180f),
            ServiceFloatingCapsulePolicy.positionFromRatio(-2f, 3f, 100f, 40f, 10f, 20f, 310f, 220f)
        )
        assertEquals(
            ServiceFloatingCapsulePolicy.RatioPosition(0f, 1f),
            ServiceFloatingCapsulePolicy.ratioFromPosition(-999f, 999f, 100f, 40f, 10f, 20f, 310f, 220f)
        )
    }

    @Test
    fun clickUsesTouchSlopThresholdPerAxis() {
        assertTrue(ServiceFloatingCapsulePolicy.isClick(0f, 0f, 8f))
        assertTrue(ServiceFloatingCapsulePolicy.isClick(8f, -8f, 8f))
        assertFalse(ServiceFloatingCapsulePolicy.isClick(8.01f, 0f, 8f))
        assertFalse(ServiceFloatingCapsulePolicy.isClick(0f, -8.01f, 8f))
        assertTrue(ServiceFloatingCapsulePolicy.isClick(0f, 0f, -1f))
        assertFalse(ServiceFloatingCapsulePolicy.isClick(0.01f, 0f, -1f))
    }
}
