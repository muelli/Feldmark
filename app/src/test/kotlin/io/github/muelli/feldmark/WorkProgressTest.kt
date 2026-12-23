// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.muelli.feldmark.engine.EngineState
import io.github.muelli.feldmark.parser.AttackStep
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class WorkProgressTest {

    @get:Rule
    val compose = createComposeRule()

    private fun work(silence: Long) = WorkState(
        "card", WorkKind.FIND_KEYS, WorkStatus.RUNNING, step = AttackStep.DICTIONARY, keys = 170, tried = 38,
        moved = System.nanoTime() - TimeUnit.SECONDS.toNanos(silence),
    )

    @Test
    fun aSilentProxmarkIsNamedUntilTheSearchGoesOn() {
        var state by mutableStateOf(work(silence = 5))
        compose.setContent { MaterialTheme { Column { WorkProgress(state, EngineState(), {}, 0, 32) } } }
        val notice = compose.onNodeWithText("No answer from the Proxmark for 00:", substring = true)
        notice.assertDoesNotExist()
        state = work(silence = 25)
        notice.assertIsDisplayed()
        // Lists of keys can follow each other faster than the clock ticks.
        state = work(silence = 0)
        notice.assertDoesNotExist()
    }
}
