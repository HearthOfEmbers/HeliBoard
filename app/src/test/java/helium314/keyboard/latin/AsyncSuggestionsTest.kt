// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import helium314.keyboard.ShadowBinaryDictionaryUtils
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.Keyboard
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.common.ComposedData
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValuesForSuggestion
import helium314.keyboard.latin.suggestions.SuggestionResults
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.time.Duration
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 *  Tests for updating the suggestion strip without making the main thread wait for the dictionaries.
 *  Other than in [InputLogicTest], the handlers are real, and there is a keyboard. The main looper
 *  only runs when the test tells it to, the looper of the thread that fetches suggestions runs on its own.
 *  The dictionaries are replaced by [SlowFacilitator], which answers when the test allows it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [
    ShadowLocaleManagerCompat::class,
    ShadowInputMethodManager2::class,
    ShadowInputMethodService::class,
    ShadowBinaryDictionaryUtils::class,
    SlowFacilitator::class,
])
class AsyncSuggestionsTest {
    private val latinIME = Robolectric.setupService(LatinIME::class.java)
    private val inputLogic get() = latinIME.mInputLogic
    private val mainLooper = shadowOf(Looper.getMainLooper())
    private val updateDelay = Duration.ofMillis(
        latinIME.resources.getInteger(R.integer.config_delay_in_milliseconds_to_update_suggestions).toLong())

    private val text get() = ShadowInputMethodService.text
    private val shownSuggestions get() = inputLogic.mSuggestedWords.suggestedWordInfoList.map { it.word }

    init {
        // suggestions are only fetched if there is a keyboard
        KeyboardSwitcher.getInstance().onCreateInputView(latinIME, true)
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
    }

    @BeforeTest fun setUp() {
        dictionary.clear()
        nextWords = emptyList()
        lookups.clear()
        lookupStarted.drainPermits()
        finishedLookups.drainPermits()
        openDictionary()
        ShadowInputMethodService.reset()
        latinIME.prefs().edit {
            clear()
            putBoolean(Settings.PREF_AUTO_CORRECTION, true)
            putBoolean(Settings.PREF_MORE_AUTO_CORRECTION, true)
            putFloat(Settings.PREF_AUTO_CORRECT_CONFIDENCE, 0.9f)
        }
        val editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        latinIME.mHandler.onStartInput(editorInfo, false)
        latinIME.mHandler.onStartInputView(editorInfo, false)
        mainLooper.idle()
    }

    @AfterTest fun tearDown() {
        openDictionary() // don't leave a thread waiting
    }

    @Test fun `main thread does not wait for suggestions`() {
        dictionary["hel"] = listOf("hello" to 650000, "help" to 620000)
        closeDictionary()
        type("hel")

        // must return while the lookup is still in progress
        runSuggestionStripUpdate()
        assertLookupStarted()
        assertEquals(listOf("hel"), lookups)
        assertFalse("hello" in shownSuggestions)
        assertEquals("hel", text)

        openDictionary()
        waitFor("suggestions for hel") { "hello" in shownSuggestions }
        assertEquals("hel", inputLogic.mSuggestedWords.typedWordInfo?.word)
        assertEquals(listOf("hel"), lookups)
        assertEquals("hel", text)
    }

    @Test fun `suggestions are shown while typing a word`() {
        // scores are too low for autocorrect
        dictionary["h"] = listOf("he" to 1000)
        dictionary["he"] = listOf("he" to 1000, "her" to 900)
        dictionary["hel"] = listOf("hello" to 1000, "help" to 900)
        "hel".forEach {
            type(it.toString())
            runSuggestionStripUpdate()
            waitFor("suggestions after $it") { inputLogic.mSuggestedWords.typedWordInfo?.word == text }
        }
        assertEquals(listOf("h", "he", "hel"), lookups)
        assertEquals(listOf("hel", "hello", "help"), shownSuggestions)
    }

    @Test fun `space right after the last letter autocorrects`() {
        dictionary["henlo"] = helloSuggestions
        // no time for the suggestion strip update
        type("henlo ")
        assertEquals("hello ", text)
        assertEquals(listOf("henlo"), lookups)
    }

    @Test fun `space after suggestions are shown autocorrects`() {
        dictionary["henlo"] = helloSuggestions
        type("henlo")
        runSuggestionStripUpdate()
        waitFor("suggestions for henlo") { inputLogic.mSuggestedWords.willAutoCorrect }
        type(" ")
        assertEquals("hello ", text)
        assertEquals(listOf("henlo"), lookups)
    }

    @Test fun `space while suggestions are fetched autocorrects without fetching again`() {
        dictionary["henlo"] = helloSuggestions
        closeDictionary()
        type("henlo")
        runSuggestionStripUpdate()
        assertLookupStarted()

        // the main thread waits when space is pressed, so the dictionary has to answer from a different thread
        val answer = thread {
            Thread.sleep(30)
            openDictionary()
        }
        type(" ")
        answer.join()
        assertEquals("hello ", text)
        assertEquals(listOf("henlo"), lookups)
    }

    @Test fun `letter while suggestions are fetched does not wait and drops outdated suggestions`() {
        dictionary["he"] = listOf("her" to 650000)
        dictionary["hel"] = listOf("hello" to 650000, "help" to 620000)
        closeDictionary()
        type("he")
        runSuggestionStripUpdate()
        assertLookupStarted()

        // would never return if it waited for the dictionary
        type("l")
        assertEquals("hel", text)

        // suggestions for "he" arrive now, but the word is "hel"
        openDictionary()
        waitForLookupResult()
        assertFalse("her" in shownSuggestions)

        runSuggestionStripUpdate()
        waitFor("suggestions for hel") { "hello" in shownSuggestions }
        assertFalse("her" in shownSuggestions)
        assertEquals(listOf("he", "hel"), lookups)
    }

    @Test fun `pending prefixes are coalesced before reaching a slow dictionary`() {
        dictionary["he"] = listOf("her" to 650000)
        dictionary["hel"] = listOf("help" to 650000)
        dictionary["hell"] = listOf("hello" to 650000)
        closeDictionary()
        type("he")
        runSuggestionStripUpdate()
        assertLookupStarted()
        type("l")
        runSuggestionStripUpdate()
        type("l")
        runSuggestionStripUpdate()
        assertEquals("hell", text)
        openDictionary()
        waitFor("latest suggestions") { "hello" in shownSuggestions }
        assertEquals(listOf("he", "hell"), lookups)
        assertFalse("help" in shownSuggestions)
    }

    @Test fun `fast space keeps literal text when lookup stalls and ignores its late result`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPE_ON_PRESS, true) }
        assertTrue(Settings.getValues().mTypeOnPress)
        dictionary["henlo"] = helloSuggestions
        closeDictionary()
        type("henlo")
        runSuggestionStripUpdate()
        assertLookupStarted()
        type(" w")
        assertEquals("henlo w", text)
        openDictionary()
        waitForLookupResult()
        assertFalse("hello" in shownSuggestions)
        assertEquals("henlo w", text)
    }

    @Test fun `fast space can still correct a word before deferred suggestions start`() {
        latinIME.prefs().edit { putBoolean(Settings.PREF_TYPE_ON_PRESS, true) }
        assertTrue(Settings.getValues().mTypeOnPress)
        dictionary["henlo"] = helloSuggestions
        type("henlo ")
        assertEquals("hello ", text)
        assertEquals(listOf("henlo"), lookups)
    }

    @Test fun `instant space commits the settled correction and separator in one edit`() {
        latinIME.prefs().edit {
            putBoolean(Settings.PREF_TYPE_ON_PRESS, true)
            putBoolean(Settings.PREF_SPACE_ON_PRESS, true)
        }
        assertTrue(Settings.getValues().mSpaceOnPress)
        dictionary["henlo"] = helloSuggestions
        type("henlo")
        runSuggestionStripUpdate()
        waitFor("correction") { inputLogic.mSuggestedWords.willAutoCorrect }
        latinIME.onEvent(Event.createSoftwareKeypressEvent(' '.code, 0, 300, 700, false))
        assertEquals("hello ", text)
        val committed = ShadowInputMethodService.commits.single() as android.text.Spanned
        assertEquals(text, committed.toString())
        val span = committed.getSpans(0, committed.length, android.text.style.SuggestionSpan::class.java).single()
        assertEquals(0, committed.getSpanStart(span))
        assertEquals(5, committed.getSpanEnd(span))
        assertEquals(0, ShadowInputMethodService.lastCorrection?.offset)
        assertEquals(text.length, inputLogic.mConnection.expectedSelectionEnd)
        assertEquals(0, ShadowInputMethodService.batchEdit)
        type("w")
        assertEquals("hello w", text)
    }

    @Test fun `instant space follows type on touch and can be disabled independently`() {
        latinIME.prefs().edit {
            putBoolean(Settings.PREF_TYPE_ON_PRESS, false)
            putBoolean(Settings.PREF_SPACE_ON_PRESS, true)
        }
        assertFalse(Settings.getValues().mSpaceOnPress)
        latinIME.prefs().edit {
            putBoolean(Settings.PREF_TYPE_ON_PRESS, true)
            putBoolean(Settings.PREF_SPACE_ON_PRESS, false)
        }
        assertTrue(Settings.getValues().mTypeOnPress)
        assertFalse(Settings.getValues().mSpaceOnPress)
    }

    @Test fun `suggestions are dropped when the cursor moved`() {
        dictionary["hel"] = listOf("hello" to 650000, "help" to 620000)
        type("first ")
        runSuggestionStripUpdate()
        waitFor("idle") { mainLooper.isIdle }
        lookupStarted.drainPermits()
        finishedLookups.drainPermits()
        closeDictionary()
        type("hel")
        runSuggestionStripUpdate()
        assertLookupStarted()

        // the user taps the start of the text
        val oldCursor = ShadowInputMethodService.selectionStart
        ShadowInputMethodService.selectionStart = 0
        ShadowInputMethodService.selectionEnd = 0
        latinIME.onUpdateSelection(oldCursor, oldCursor, 0, 0,
            ShadowInputMethodService.composingStart, ShadowInputMethodService.composingEnd)

        openDictionary()
        waitForLookupResult()
        assertFalse("hello" in shownSuggestions)
        assertEquals("first hel", text)
    }

    @Test fun `next word suggestions are shown after a word`() {
        dictionary["hello"] = listOf("hello" to 1650000)
        nextWords = listOf("world" to 240, "there" to 200)
        type("hello ")
        runSuggestionStripUpdate()
        waitFor("next word suggestions") { "world" in shownSuggestions }
        assertEquals("hello ", text)
        assertEquals(listOf("world", "there"), shownSuggestions)
    }

    private val helloSuggestions = listOf("hello" to 650000, "hell" to 620000, "hem" to 100000)

    private fun type(text: String) = text.forEach {
        latinIME.onEvent(Event.createEventForCodePointFromUnknownSource(it.code))
    }

    /** Lets the time pass after which the suggestion strip is updated, and handles everything that is due until then. */
    private fun runSuggestionStripUpdate() = mainLooper.idleFor(updateDelay)

    private fun assertLookupStarted() =
        assertTrue(lookupStarted.tryAcquire(TIMEOUT_SECONDS, TimeUnit.SECONDS), "suggestions were not requested")

    /** Waits until fetching suggestions is done, and gives the result the chance to be shown. */
    private fun waitForLookupResult() {
        assertTrue(finishedLookups.tryAcquire(TIMEOUT_SECONDS, TimeUnit.SECONDS), "suggestions were not fetched")
        // the result is posted to the main looper right after the lookup
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500)
        while (mainLooper.isIdle && System.nanoTime() < end)
            Thread.sleep(2)
        mainLooper.idle()
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
        while (true) {
            mainLooper.idle()
            if (condition()) return
            if (System.nanoTime() > end) fail("timeout waiting for $what")
            Thread.sleep(2)
        }
    }
}

private const val TIMEOUT_SECONDS = 10L

// suggestions (word and score) by typed word
private val dictionary = ConcurrentHashMap<String, List<Pair<String, Int>>>()
@Volatile private var nextWords = emptyList<Pair<String, Int>>()
// the typed words suggestions were requested for
private val lookups = CopyOnWriteArrayList<String>()
private val lookupStarted = Semaphore(0)
private val finishedLookups = Semaphore(0)
@Volatile private var dictionaryGate = CountDownLatch(0)

/** Requests for suggestions will not be answered until [openDictionary] is called. */
private fun closeDictionary() {
    dictionaryGate = CountDownLatch(1)
}

private fun openDictionary() = dictionaryGate.countDown()

@Implements(DictionaryFacilitatorImpl::class)
class SlowFacilitator {
    @Implementation
    fun getCurrentLocale(): Locale = Locale.ENGLISH
    @Implementation
    fun getMainLocale(): Locale = Locale.ENGLISH
    @Implementation
    fun hasAtLeastOneInitializedMainDictionary() = true // otherwise no autocorrect
    @Implementation
    fun getSuggestionResults(composedData: ComposedData, ngramContext: NgramContext, keyboard: Keyboard,
                             settingsValuesForSuggestion: SettingsValuesForSuggestion, sessionId: Int, inputStyle: InputStyle
    ): SuggestionResults {
        val typedWord = composedData.mTypedWord
        if (typedWord.isEmpty()) // next word suggestions, these are also used for deciding about autocorrect
            return suggestionResults(nextWords.map { suggestion(it.first, it.second, Locale.ENGLISH) })
        lookups.add(typedWord)
        lookupStarted.release()
        dictionaryGate.await()
        val results = suggestionResults(dictionary[typedWord].orEmpty().map { suggestion(it.first, it.second, Locale.ENGLISH) })
        finishedLookups.release()
        return results
    }
    @Implementation
    fun addToUserHistory(suggestion: String, wasAutoCapitalized: Boolean, ngramContext: NgramContext,
                         timeStampInSeconds: Long, blockPotentiallyOffensive: Boolean) = Unit
}
