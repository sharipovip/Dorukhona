package com.darmon.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the focused input and the action below it visible while the IME is open.
 *
 * `adjustResize` alone changes the available height but does not guarantee that
 * a deeply nested field is scrolled into the visible part of a dialog or form.
 * This modifier is deliberately small so every form can use the same behavior.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.keyboardAwareField(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    return this
        .bringIntoViewRequester(requester)
        .onFocusChanged { focusState ->
            if (focusState.isFocused) {
                scope.launch {
                    // Wait for the IME to start resizing the window, then ask
                    // twice: once immediately and once after the insets settle.
                    requester.bringIntoView()
                    delay(120)
                    requester.bringIntoView()
                }
            }
        }
}

/** A scrollable form with bottom space reserved for the IME and navigation bar. */
@Composable
fun KeyboardAwareColumn(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .imePadding()
            .verticalScroll(rememberScrollState()),
    ) {
        content()
    }
}
