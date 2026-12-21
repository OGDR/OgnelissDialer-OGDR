
package com.ogneliss.dialer.ui.components

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry

/**
 * SCREEN TRANSITIONS.
 *
 * ── Why animations matter ──────────────────────────────────────────────────
 * Instantly replacing content makes it difficult to understand where you
 * have landed: deeper into the app or back. The user loses their sense of
 * structure and starts pressing "back" at random. Movement answers
 * this question without words.
 *
 * ── Why these durations ────────────────────────────────────────────────────
 * 250 ms to enter, 200 ms to exit. Leaving is faster than arriving:
 * waiting for a new screen is more frustrating than seeing the old one
 * disappear.
 *
 * Beyond 300 ms, animations start to feel like the app is sluggish —
 * and "takes too long to open" is the main complaint in dialer reviews.
 * Here, speed matters more than smoothness.
 *
 * ── Predictive back compatibility ──────────────────────────────────────────
 * On Android 14+, the system shows a preview of the return transition
 * while the user's finger is still on the screen. Our transitions use
 * offset and transparency, which the system can animate in reverse.
 * Exotic effects would break this preview.
 */
object Motion {

    private const val ENTER_MS = 100
    private const val EXIT_MS = 100

    /**
     * DURATIONS FOR OTHER ANIMATIONS.
     *
     * ══════════════════════════════════════════════════════════════════════
     * WHY THEY ARE CENTRALIZED HERE
     * ══════════════════════════════════════════════════════════════════════
     * Screen transitions were defined here, but everything else used
     * hardcoded values: 220 for the empty state, 300 for the call banner,
     * and 750 for the placeholder pulsing. These values were chosen at
     * different times by different people; an 80-millisecond difference
     * is not noticeable individually, but collectively it makes the app
     * feel inconsistent.
     *
     * ── Three durations for everything ─────────────────────────────────────
     * QUICK   — appearance and disappearance of small elements: tooltip, label,
     *           empty state. Faster than 150 ms is perceived by the eye
     *           as a jerk; slower than 250 ms feels like a delay.
     * NORMAL  — in-place state change: call banner color,
     *           panel expansion.
     * SLOW    — only for things that repeat endlessly: list placeholder
     *           pulsing. A slow rhythm is needed there so
     *           movement does not distract from reading.
     */
    const val QUICK_MS = 200

    const val NORMAL_MS = 200

    const val SLOW_MS = 500

    /*
     * SECTION TRANSITIONS — ALWAYS FADE (2.10.5, owner: "Sometimes there's
     * a slide, sometimes an appearance. Better to keep only the appearance").
     *
     * Previously: fading was selected based on the transition's endpoint
     * routes (isSectionList). Two cases bypassed it: entering the call log —
     * "dialer" had no enter transition of its own, so the default slide was used;
     * and a section returning to a conversation or card previously opened
     * within it (restoreState) — the nested screen used its own slide.
     * Now: SectionNavigator.open marks the screen being left, and any
     * transition from that screen uses a fade, regardless of the incoming route.
     *
     * The marker is the back stack entry ID. There is no need to clear it:
     * this entry can only be revisited by the next section transition,
     * which sets its own marker.
     */
    private var sectionSwitchFrom: String? = null

    /** Leaving for another section (SectionNavigator.open): transition from [fromEntryId] uses a fade. */
    fun markSectionSwitch(fromEntryId: String?) {
        sectionSwitchFrom = fromEntryId
    }

    /** Leaving [entryId] is a section transition (checked by SectionNavigatorTest). */
    internal fun isSectionSwitchFrom(entryId: String?): Boolean =
        entryId != null && entryId == sectionSwitchFrom

    private fun AnimatedContentTransitionScope<*>.isSectionSwitch(): Boolean =
        isSectionSwitchFrom((initialState as? NavBackStackEntry)?.id)

    /** Forward navigation: the new screen enters from the right. */
    val enterForward: AnimatedContentTransitionScope<*>.() -> EnterTransition = {
        if (isSectionSwitch()) fadeIn(tween(ENTER_MS))
        else slideInHorizontally(tween(ENTER_MS)) { fullWidth -> fullWidth / 4 } +
            fadeIn(tween(ENTER_MS))
    }

    val exitForward: AnimatedContentTransitionScope<*>.() -> ExitTransition = {
        // The previous screen moves only a quarter of the width, NOT the full width:
        // this makes it look like it remains behind rather than disappearing.
        if (isSectionSwitch()) fadeOut(tween(EXIT_MS))
        else slideOutHorizontally(tween(EXIT_MS)) { fullWidth -> -fullWidth / 4 } +
            fadeOut(tween(EXIT_MS))
    }

    /** Returning: the movement is mirrored. */
    val enterBackward: AnimatedContentTransitionScope<*>.() -> EnterTransition = {
        if (isSectionSwitch()) fadeIn(tween(ENTER_MS))
        else slideInHorizontally(tween(ENTER_MS)) { fullWidth -> -fullWidth / 4 } +
            fadeIn(tween(ENTER_MS))
    }

    val exitBackward: AnimatedContentTransitionScope<*>.() -> ExitTransition = {
        if (isSectionSwitch()) fadeOut(tween(EXIT_MS))
        else slideOutHorizontally(tween(EXIT_MS)) { fullWidth -> fullWidth / 4 } +
            fadeOut(tween(EXIT_MS))
    }

    /**
     * Switching between neighboring lists — call log ↔ contacts (1.6.0, UI
     * overview, P1). No sliding: one fades out, the other fades in.
     * Sliding would suggest "going deeper", but these are neighbors —
     * like tabs.
     */
    val enterSibling: AnimatedContentTransitionScope<*>.() -> EnterTransition = {
        fadeIn(tween(ENTER_MS))
    }

    val exitSibling: AnimatedContentTransitionScope<*>.() -> ExitTransition = {
        fadeOut(tween(EXIT_MS))
    }
}
