package com.example.ava.hub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shows what is typed on the computer. [held] are keys like Ctrl, which count for the next letter only. */
@Composable
internal fun TypingField(hands: KeyHands, held: Set<String>, onHeldUsed: () -> Unit, isOpen: Boolean, modifier: Modifier) {
    val used by rememberUpdatedState(onHeldUsed)
    val typing = remember(hands) {
        Typing(object : KeyHands by hands {
            override fun press(keys: List<String>) {
                hands.press(keys)
                used()
            }
        })
    }
    typing.held = held
    var field by remember { mutableStateOf(TextFieldValue(MARK, TextRange(1))) }
    var isFocused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val focuses = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(isOpen) {
        if (isOpen) {
            focus.requestFocus()
            keyboard?.show()
        } else focuses.clearFocus()
    }
    Box(modifier.background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(14.dp)), Alignment.CenterStart) {
        BasicTextField(
            field,
            onValueChange = { new ->
                val text = typing.change(new.text)
                field = if (text != new.text) TextFieldValue(text, TextRange(text.length))
                // the mark stays in front of everything
                else if (new.selection.min < 1) new.copy(selection = TextRange(maxOf(1, new.selection.start), maxOf(1, new.selection.end)))
                else new
            },
            Modifier.padding(horizontal = 14.dp).focusRequester(focus).semantics { contentDescription = "Type on the PC" }.onFocusChanged {
                isFocused = it.isFocused
                if (!it.isFocused) field = TextFieldValue(typing.restart(), TextRange(1))
            },
            textStyle = TextStyle(Color.White, 16.sp, FontWeight.Bold, fontFamily = LocalHubFonts.current.text),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Text),
            maxLines = 1, cursorBrush = SolidColor(Color(0xFF0A84FF))
        )
        if (field.text == MARK) Words(
            if (isFocused) "Type…" else "Tap to type", 16f, Modifier.padding(horizontal = 16.dp), Color.White.copy(alpha = 0.4f)
        )
    }
}
