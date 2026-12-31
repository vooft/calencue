package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import io.github.vooft.calencue.settings.NoteEditorMode
import io.github.vooft.calencue.ui.theme.CalenCueTheme
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** The note editor on a real, off-screen composition. */
class NoteEditorTest : FunSpec({
    class Harness(initial: String, initialMode: NoteEditorMode = NoteEditorMode.FORMATTED) {
        var draft by mutableStateOf(initial)
        var mode by mutableStateOf(initialMode)
        val changes = mutableListOf<String>()
        private var time = 0L
        val scene = ImageComposeScene(width = 400, height = 400, density = Density(1f)) {
            CalenCueTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    NoteEditor(
                        draft = draft,
                        onDraftChange = {
                            changes += it
                            draft = it
                        },
                        mode = mode,
                        enabled = true,
                        placeholder = "Only you can see this",
                    )
                }
            }
        }

        fun settle() = repeat(6) { scene.render(time.also { time += 16_000_000L }) }

        fun click(x: Float, y: Float) {
            scene.sendPointerEvent(PointerEventType.Move, Offset(x, y))
            scene.sendPointerEvent(PointerEventType.Press, Offset(x, y))
            scene.sendPointerEvent(PointerEventType.Release, Offset(x, y))
            settle()
        }
    }

    val plain = "* star list\n* kept as written\n\n\n\nList<String> &amp; more  "

    test("opening a note formatted, and switching the mode, leaves its text alone") {
        val harness = Harness(plain)
        harness.scene.use {
            harness.settle()
            harness.mode = NoteEditorMode.MARKDOWN
            harness.settle()
            harness.mode = NoteEditorMode.FORMATTED
            harness.settle()
            harness.changes shouldBe emptyList()
            harness.draft shouldBe plain
        }
    }

    test("text that arrives from outside is shown without being rewritten") {
        val harness = Harness("first")
        harness.scene.use {
            harness.settle()
            harness.draft = plain
            harness.settle()
            harness.draft = ""
            harness.settle()
            harness.changes shouldBe emptyList()
        }
    }

    test("a formatting button changes the draft to Markdown") {
        val harness = Harness("buy milk")
        harness.scene.use {
            harness.settle()
            // The bulleted list button is the seventh in the row of formatting buttons.
            harness.click(x = 6 * 32f + 16f + 4f, y = 14f)
            harness.changes.lastOrNull() shouldBe "- buy milk"
            harness.draft shouldBe "- buy milk"
        }
    }
})
