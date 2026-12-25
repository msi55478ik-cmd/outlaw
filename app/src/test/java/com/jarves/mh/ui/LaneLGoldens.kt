package com.jarves.mh.ui

import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage

/**
 * Lane L's golden shots (fr light + fr dark). [ScreenshotBase.shot] keeps lane L's screens review-only;
 * the ones listed here are captured a second time under src/test/screenshots, so
 * `-Proborazzi.test.verify=true` fails when a pixel of these core chat cards changes.
 */
internal val LANE_L_GOLDEN_SHOTS = setOf(
    "_l03_plan_card", "_l03_stop_card", "_l2_tool_failed",
    "_l4_summary_divider", "_l4_review_running", "_l4_review_ok", "_l4_review_findings",
    "_fl1_stall_card",
    "_fl2_stop_unreachable", "_fl2_tool_tail",
)

/** Captures [name] as a golden when it is one of [LANE_L_GOLDEN_SHOTS] in fr light or fr dark. */
internal fun ScreenshotBase.laneLGolden(name: String) {
    val golden = LANE_L_GOLDEN_SHOTS.any { shot -> GOLDEN_PREFIXES.any { prefix -> name == prefix + shot } }
    if (golden) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}
