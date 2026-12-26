/*
 * Copyright (C) 2011 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */
package helium314.keyboard.latin.common

import android.content.Context
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.SuggestionSpan
import helium314.keyboard.latin.suggestions.PunctuationSuggestions
import helium314.keyboard.latin.suggestions.SuggestedWordInfo
import helium314.keyboard.latin.suggestions.SuggestedWords
import java.util.*

fun getTextWithAutoCorrectionIndicatorUnderline(context: Context?, text: String, locale: Locale?): CharSequence {
    if (text.isEmpty())
        return text
    val spannable: Spannable = SpannableString(text)
    val suggestionSpan = SuggestionSpan(context, locale, arrayOf(), SuggestionSpan.FLAG_AUTO_CORRECTION, null)
    spannable.setSpan(suggestionSpan, 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_COMPOSING)
    return spannable
}

fun getTextWithSuggestionSpan(pickedWord: String, suggestedWords: SuggestedWords,
                              locale: Locale, appendSpace: Boolean): CharSequence {
    val commitText = if (appendSpace) "$pickedWord " else pickedWord
    if (pickedWord.isEmpty() || suggestedWords.isEmpty()
        || suggestedWords.isPrediction || suggestedWords is PunctuationSuggestions
    ) {
        return commitText
    }
    val suggestionsList = mutableListOf<String>()
    for (i in suggestedWords.indices) {
        if (suggestionsList.size >= SuggestionSpan.SUGGESTIONS_MAX_SIZE) {
            break
        }
        val info = suggestedWords.getInfo(i)
        if (info.isKindOf(SuggestedWordInfo.KIND_PREDICTION)) {
            continue
        }
        if (pickedWord != info.word) {
            suggestionsList.add(info.word)
        }
    }
    // Committed suggestions have no underline flags. The locale-only constructor
    // avoids loading themed underline attributes every time a word is finished.
    val suggestionSpan = SuggestionSpan(locale, suggestionsList.toTypedArray(), 0)
    // The trailing space must stay outside the replaceable word span.
    val spannable = SpannableString(commitText)
    spannable.setSpan(suggestionSpan, 0, pickedWord.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return spannable
}
