package des.c5inco.torph.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import des.c5inco.torph.plugins.standard
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.inflate
import des.c5inco.torph.plugins.scale
import des.c5inco.torph.plugins.squash
import des.c5inco.torph.plugins.typewriter
import des.c5inco.torph.plugins.wave
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Public plugins through the real engine: `TextMorph(plugins = ...)` and the `torph-plugins` catalogue. */
@RunWith(AndroidJUnit4::class)
class PluginEngineTest {
    @get:Rule
    val rule = createComposeRule()

    private val fontSize = 24.sp

    @Test
    fun typewriterInterruptedMidMorphSettles() = interruptMidMorph(
        typewriter(), listOf("Hello", "Hello world", "Goodbye world"),
        signature = "a caret shows") { (it.motion?.caret?.value ?: 0f) > 0.5f }

    @Test
    fun waveInterruptedMidMorphSettles() = interruptMidMorph(
        wave(), listOf("Hello", "Howdy", "Hi there"),
        signature = "an arriving letter is tilted") { it.entering && abs(it.motion?.rotation?.value ?: 0f) > 1f }

    @Test
    fun squashInterruptedMidMorphSettles() = interruptMidMorph(
        squash(), listOf("Red Green Blue", "Blue Red Green", "Green Blue"), duration = 700.milliseconds,
        signature = "a staying letter is squashed") { !it.entering && !it.exiting && (it.motion?.scaleX?.value ?: 1f) > 1.2f }

    @Test
    fun inflateInterruptedMidMorphSettles() = interruptMidMorph(
        inflate(), listOf("Party time", "Pop!", "Let's go"),
        signature = "an arriving letter swells past full size") { it.entering && it.scale.value > 1.05f }

    @Test
    fun revealTurnsChangedPlaces() = interruptMidMorph(
        des.c5inco.torph.plugins.reveal(), listOf("••••", "1234", "5678"),
        signature = "a place turns edge-on") { abs(it.motion?.rotationY?.value ?: 0f) > 10f }

    @Test
    fun flapTurnsAroundTheHorizontalAxis() = interruptMidMorph(
        des.c5inco.torph.plugins.flap(), listOf("DEPARTING", "BOARDING", "DELAYED"),
        signature = "a drum turns") { abs(it.motion?.rotationX?.value ?: 0f) > 10f }

    @Test
    fun neonFlickersWhileChangingLetters() = interruptMidMorph(
        des.c5inco.torph.plugins.neon(), listOf("OPEN", "CLOSED", "OPEN LATE"),
        signature = "the glow changes strength") { (it.motion?.effect?.value ?: 0f) > 0.1f }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 31)
    fun smokeBlursWhileDrifting() = interruptMidMorph(
        des.c5inco.torph.plugins.smoke(), listOf("Incense", "Campfire", "Extinguished"),
        signature = "the blur radius grows") { (it.motion?.blur?.value ?: 0f) > 0.1f }

    /**
     * Morphs values[0] to values[1], interrupts with values[2] mid-flight, and checks that staying
     * letters carry on from where they are, that [signature] showed during the first morph, and that
     * everything comes to rest with one cancel and one complete.
     */
    private fun interruptMidMorph(
        plugin: MorphPlugin,
        values: List<String>,
        duration: Duration = 400.milliseconds,
        signature: String,
        seen: (LiveSegment) -> Boolean,
    ) {
        var text by mutableStateOf(values[0])
        lateinit var state: TextMorphState
        lateinit var density: Density
        val events = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            density = LocalDensity.current
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = fontSize),
                duration = duration,
                sizeMode = MorphSizeMode.Snap,
                respectReducedMotion = false,
                plugins = listOf(plugin),
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { assertTrue("letters: one segment per letter", state.segments.all { it.text.length == 1 }) }

        text = values[1]
        var signatureSeen = false
        repeat(12) {
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                assertTrue(state.isAnimating)
                for (ls in state.live) {
                    assertFinite(ls)
                    if (seen(ls)) signatureSeen = true
                }
            }
        }
        assertTrue("mid-morph, $signature", signatureSeen)

        // Where each staying letter is on screen just before the interruption.
        val before = HashMap<String, Pair<Float, Float>>()
        rule.runOnIdle { for (ls in state.live) if (!ls.exiting) before[ls.id] = ls.x.value to ls.y.value }
        text = values[2]
        rule.mainClock.advanceTimeByFrame()
        val em = with(density) { fontSize.toPx() }
        rule.runOnIdle {
            for (ls in state.live) {
                assertFinite(ls)
                val (x, y) = before[ls.id] ?: continue
                // One frame of motion, never a jump back to a resting place.
                assertTrue("'${ls.segment.text}' jumped ${ls.x.value - x}, ${ls.y.value - y}", abs(ls.x.value - x) < em && abs(ls.y.value - y) < em)
            }
        }

        rule.mainClock.advanceTimeBy(4000)
        rule.waitForIdle()
        rule.runOnIdle {
            assertFalse(state.isAnimating)
            assertEquals(listOf("start", "cancel", "start", "complete"), events)
            assertEquals(state.segments.size, state.liveCount)
            for (ls in state.live) {
                val name = "'${ls.segment.text}'"
                assertEquals("$name alpha", 1f, ls.alpha.value)
                assertEquals("$name scale", 1f, ls.scale.value)
                assertFalse("$name x at rest", ls.x.active)
                assertFalse("$name y at rest", ls.y.active)
                val m = ls.motion ?: continue
                assertEquals("$name scaleX", 1f, m.scaleX.value)
                assertEquals("$name scaleY", 1f, m.scaleY.value)
                assertEquals("$name rotation", 0f, m.rotation.value)
                assertEquals("$name caret", 0f, m.caret.value)
            }
        }
    }

    private fun assertFinite(ls: LiveSegment) {
        val m = ls.motion
        val values = floatArrayOf(
            ls.x.value, ls.y.value, ls.alpha.value, ls.scale.value,
            m?.scaleX?.value ?: 1f, m?.scaleY?.value ?: 1f, m?.rotation?.value ?: 0f, m?.caret?.value ?: 0f,
        )
        assertTrue("'${ls.segment.text}' has a non-finite value: ${values.toList()}", values.all { it.isFinite() })
    }

    @Test
    fun anEqualPluginListOnEveryRecompositionLeavesTheMorphAlone() {
        var text by mutableStateOf("Hello")
        var recompose by mutableIntStateOf(0)
        lateinit var state: TextMorphState
        val events = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            recompose // read, so every bump builds a new list
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = fontSize),
                respectReducedMotion = false,
                plugins = listOf(wave(), scale(0.5f)),
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        text = "Howdy"
        rule.mainClock.advanceTimeByFrame()
        lateinit var firstOptions: MorphOptions
        rule.runOnIdle { firstOptions = state.options }
        repeat(5) {
            recompose++
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                assertSame("an equal list must not replace the options", firstOptions, state.options)
                assertTrue(state.isAnimating)
            }
        }
        rule.mainClock.advanceTimeBy(4000)
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("start", "complete"), events) }
    }

    @Test
    fun theFirstPluginsEaseAppliesWhenTextMorphSetsNone() {
        var plugins by mutableStateOf<List<MorphPlugin>>(listOf(standard(), wave()))
        var ease by mutableStateOf<MorphEase?>(null)
        lateinit var state: TextMorphState
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text = "Hi", state = state, plugins = plugins, ease = ease)
        }
        val waveSpring = MorphEase.Spring(stiffness = 320f, damping = 14f)
        rule.runOnIdle { assertEquals(waveSpring, state.options.resolvedEase) }
        ease = MorphEase.Curve(MorphEasings.Linear)
        rule.runOnIdle { assertEquals(MorphEase.Curve(MorphEasings.Linear), state.options.resolvedEase) }
        ease = null
        plugins = listOf(standard())
        rule.runOnIdle { assertEquals(MorphEase.Curve(), state.options.resolvedEase) }
        plugins = defaultPlugins
        rule.runOnIdle { assertEquals(MorphEase.Curve(), state.options.resolvedEase) }
    }

    @Test
    fun switchingPluginsOffLeavesADelayedTrackWaiting() {
        val late = morphPlugin("late") {
            text { enter { from(alpha = 0f, offsetY = 10f, rotation = 20f, delay = 300.milliseconds) } }
        }
        interruptPluginMorphWithEmptyList(late) { frame, twin ->
            // The plugin morph started at frame 1, so its delay runs until about frame 19.
            if (frame == 12) {
                assertEquals("'world' still waits to fade in", 0f, twin.alpha.value)
                assertEquals("'world' still waits to turn", 20f, twin.motion!!.rotation.value)
                assertEquals("'world' still waits to drop", 10f, twin.y.value - twin.y.target, 1e-3f)
            }
        }
    }

    @Test
    fun switchingPluginsOffLeavesKeyframesRunning() {
        val hold = morphPlugin("hold") {
            text {
                enter {
                    keyframes(ease = MorphEase.Curve(MorphEasings.Linear)) {
                        at(0f, alpha = 0f)
                        at(0.8f, alpha = 0f)
                        at(1f, alpha = 1f)
                    }
                }
            }
        }
        interruptPluginMorphWithEmptyList(hold) { frame, twin ->
            // Linear over 400 ms from frame 1: alpha holds at 0 until about frame 21.
            if (frame == 16) assertEquals("'world' still holds", 0f, twin.alpha.value)
        }
    }

    @Test
    fun removingTheRotationPluginSettlesTheTurnOverTheMorphDuration() {
        val slowTurn = morphPlugin("slow-turn") {
            text { enter { from(rotation = 30f, duration = 1000.milliseconds, ease = MorphEase.Curve(MorphEasings.Linear)) } }
        }
        var text by mutableStateOf("Hello")
        var plugins by mutableStateOf(listOf(slowTurn))
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text, state = state, plugins = plugins, respectReducedMotion = false,
                ease = MorphEase.Curve(MorphEasings.Linear), duration = 400.milliseconds)
        }
        rule.mainClock.advanceTimeByFrame()
        text = "Hello world"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        val turn = rule.runOnIdle { state.live.single { it.segment.text == "world" }.motion!!.rotation }
        plugins = emptyList()
        text = "Hello world again"
        rule.mainClock.advanceTimeByFrame()
        val interrupted = rule.runOnIdle { turn.value }
        assertTrue(interrupted in 25f..30f)
        repeat(10) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle { assertEquals(interrupted * 0.6f, turn.value, 0.01f) }
        repeat(16) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle { assertEquals(0f, turn.value, 0f) }
    }

    /**
     * Morphs "Hello" to "Hello world" under [plugin] in two states on one clock. Three frames in,
     * one turns plugins off and appends " again", so its "world" stays where it is; the twin carries
     * on undisturbed. On every later frame the interrupted "world" must match the twin's exactly,
     * and [observe] checks the twin really was mid-track.
     */
    private fun interruptPluginMorphWithEmptyList(plugin: MorphPlugin, observe: (frame: Int, twin: LiveSegment) -> Unit) {
        var text by mutableStateOf("Hello")
        var plugins by mutableStateOf<List<MorphPlugin>>(listOf(plugin))
        var twinText by mutableStateOf("Hello")
        lateinit var state: TextMorphState
        lateinit var twin: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Column {
                state = rememberTextMorphState()
                TextMorph(
                    text = text, state = state, style = TextStyle(fontSize = fontSize), duration = 400.milliseconds,
                    sizeMode = MorphSizeMode.Snap, respectReducedMotion = false, plugins = plugins,
                )
                twin = rememberTextMorphState()
                TextMorph(
                    text = twinText, state = twin, style = TextStyle(fontSize = fontSize), duration = 400.milliseconds,
                    sizeMode = MorphSizeMode.Snap, respectReducedMotion = false, plugins = listOf(plugin),
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
        text = "Hello world"
        twinText = "Hello world"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        plugins = emptyList()
        text = "Hello world again"
        for (frame in 4..90) {
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                val word = state.live.single { !it.exiting && it.segment.text.trim() == "world" }
                val other = twin.live.single { !it.exiting && it.segment.text.trim() == "world" }
                assertFinite(word)
                val m = word.motion
                val n = other.motion
                assertEquals("frame $frame x", other.x.value, word.x.value, 1e-3f)
                assertEquals("frame $frame y", other.y.value, word.y.value, 1e-3f)
                assertEquals("frame $frame alpha", other.alpha.value, word.alpha.value, 1e-4f)
                assertEquals("frame $frame scale", other.scale.value, word.scale.value, 1e-4f)
                assertEquals("frame $frame rotation", n?.rotation?.value ?: 0f, m?.rotation?.value ?: 0f, 1e-3f)
                observe(frame, other)
            }
        }
        rule.runOnIdle {
            val word = state.live.single { !it.exiting && it.segment.text.trim() == "world" }
            assertFalse("'world' comes to rest", word.x.active || word.y.active || word.alpha.active || (word.motion?.rotation?.active ?: false))
            assertEquals(1f, word.alpha.value)
        }
    }

    @Test
    fun aStandalonePluginReusingOdometerDigitsContinuesAnInterruptedRoll() = interruptRollUnder(extends = null)

    @Test
    fun aPluginExtendingFadeAndReusingOdometerDigitsContinuesAnInterruptedRoll() = interruptRollUnder(extends = fade())

    @Test
    fun aPluginInheritingOdometerStateFromItsBaseContinuesAnInterruptedRoll() {
        // A hand-written base that prepares odometer()'s state but asks for no snapshots itself.
        val rollState = object : MorphPlugin {
            override val name: String = "roll-state"
            override fun prepare(context: MorphPrepareContext): Any? = odometer().prepare(context)
        }
        interruptRollUnder(extends = rollState, ownPrepare = false)
    }

    /**
     * A plugin, on [extends] or alone, whose digit hooks are odometer()'s and whose state is too, from its
     * own prepare or else its base's, rolls 1 to 5, is interrupted with 9 mid-roll, and must continue
     * from the digit on screen rather than from 5.
     */
    private fun interruptRollUnder(extends: MorphPlugin?, ownPrepare: Boolean = true) {
        val base = odometer()
        val wheel = base.kinds.getValue(MorphKinds.WHEEL_UP)
        val ownDigits = morphPlugin("own-digits", extends = extends) {
            if (ownPrepare) prepare { base.prepare(it) }
            claim { word, ctx -> base.claim(word, ctx) }
            segment { word, ctx -> base.segment(word, ctx) }
            affinity { a, b -> base.affinity(a, b) }
            kind(MorphKinds.WHEEL_UP) {
                enter { wheel.enter!!(this) }
                persist { wheel.persist!!(this) }
                exit { wheel.exit!!(this) }
            }
            kind(MorphKinds.WHEEL_DOWN) {
                enter { wheel.enter!!(this) }
                persist { wheel.persist!!(this) }
                exit { wheel.exit!!(this) }
            }
        }
        var text by mutableStateOf("1")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = fontSize),
                duration = 400.milliseconds,
                sizeMode = MorphSizeMode.Snap,
                respectReducedMotion = false,
                plugins = listOf(ownDigits),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        text = "5"
        repeat(6) { rule.mainClock.advanceTimeByFrame() }
        lateinit var shown: String
        rule.runOnIdle {
            val rolling = state.live.single { !it.exiting && it.segment.text == "5" }
            assertFalse("the wheel replaces 1", state.live.any { it.exiting })
            val strip = rolling.strip!!
            shown = strip[rolling.stripProgress.value.toInt().coerceIn(0, strip.size - 1)].layoutInput.text.text
            assertTrue("mid-roll, a digit before 5 shows, not '$shown'", shown in listOf("1", "2", "3", "4"))
        }
        text = "9"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val rolling = state.live.single { !it.exiting && it.segment.text == "9" }
            assertFalse("the old wheel must not draw its unseen 5", state.live.any { it.exiting })
            // The setup frame rolls on first, so the strip may start one digit later, but never back at 5.
            val first = rolling.strip!!.first().layoutInput.text.text
            assertTrue("the new roll starts from the digit on screen ($shown or later), not '$first'", first >= shown && first < "5")
        }
    }

    @Test
    fun aPluginListSwitchedOffAndBackOnRunsItsHooksAgain() {
        val seen = ArrayList<String>()
        val rise = morphPlugin("rise") { text { enter { seen += segment.text.trim(); from(offsetY = 20f) } } }
        val list = listOf(rise)
        var text by mutableStateOf("Hello")
        var plugins by mutableStateOf<List<MorphPlugin>>(list)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text = text, state = state, style = TextStyle(fontSize = fontSize), respectReducedMotion = false, plugins = plugins)
        }
        rule.mainClock.advanceTimeByFrame()
        text = "Hello world"
        repeat(60) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle { assertTrue("the hook ran: $seen", "world" in seen) }

        // Off with no text change, then back on with the very same list instance.
        plugins = emptyList()
        repeat(5) { rule.mainClock.advanceTimeByFrame() }
        plugins = list
        repeat(5) { rule.mainClock.advanceTimeByFrame() }
        seen.clear()
        text = "Hello world again"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertTrue("the hook ran again: $seen", "again" in seen)
            val again = state.live.single { !it.exiting && it.segment.text.trim() == "again" }
            assertTrue("'again' rises into place: ${again.y.value} to ${again.y.target}", again.y.active && again.y.value - again.y.target > 1f)
        }
    }

    @Test
    fun lineBreaksNeverReachAHook() {
        val seen = ArrayList<String>()
        val recorder = morphPlugin("recorder", extends = standard()) {
            text {
                enter { seen += segment.text; from(alpha = 0f) }
                persist { seen += segment.text }
                exit { seen += segment.text; to(alpha = 0f) }
            }
        }
        var text by mutableStateOf("one\ntwo")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text = text, state = state, style = TextStyle(fontSize = fontSize), respectReducedMotion = false, plugins = listOf(recorder))
        }
        rule.mainClock.advanceTimeByFrame()
        text = "zero one\ntwo\nthree"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        text = "one two"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertTrue("hooks ran: $seen", "three" in seen && "zero" in seen)
            assertFalse("a hook saw a line break: $seen", seen.any { it.contains('\n') })
            assertTrue("a leaving line break still fades", state.live.any { it.exiting && it.segment.isNewline })
        }
        rule.mainClock.advanceTimeBy(4000)
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(state.segments.size, state.liveCount) }
    }
}
