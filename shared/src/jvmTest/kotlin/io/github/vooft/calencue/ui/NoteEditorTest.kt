package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import io.github.vooft.calencue.settings.NoteEditorMode
import io.github.vooft.calencue.ui.theme.CalenCueTheme
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.awt.Component
import java.awt.event.KeyEvent as AwtKeyEvent

/** The note editor on a real, off-screen composition. */
class NoteEditorTest : FunSpec({
    class Harness(initial: String, initialMode: NoteEditorMode = NoteEditorMode.FORMATTED) {
        var draft by mutableStateOf(initial)
        var mode by mutableStateOf(initialMode)
        val changes = mutableListOf<String>()
        private var time = 0L
        private val source = object : Component() {}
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

        // Compose offers no public way to make a key event outside of a window.
        @OptIn(InternalComposeUiApi::class)
        fun type(character: Char) {
            val typed = AwtKeyEvent(source, AwtKeyEvent.KEY_TYPED, 0L, 0, AwtKeyEvent.VK_UNDEFINED, character)
            scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, character.code, false, false, false, false, typed))
            settle()
        }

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

    test("typing into the formatted editor changes the draft") {
        val harness = Harness("buy milk")
        harness.scene.use {
            harness.settle()
            harness.click(x = 200f, y = 200f)
            harness.type('!')
            harness.changes.size shouldBe 1
            harness.draft.replace("!", "") shouldBe "buy milk"
            harness.draft.count { it == '!' } shouldBe 1
        }
    }

    test("typing into the Markdown source changes the draft") {
        val harness = Harness("buy milk", NoteEditorMode.MARKDOWN)
        harness.scene.use {
            harness.settle()
            harness.click(x = 200f, y = 100f)
            harness.type('!')
            harness.draft.replace("!", "") shouldBe "buy milk"
            harness.draft.count { it == '!' } shouldBe 1
        }
    }
})
