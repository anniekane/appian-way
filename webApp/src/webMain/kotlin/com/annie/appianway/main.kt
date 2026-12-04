@file:OptIn(ExperimentalWasmJsInterop::class)

package com.annie.appianway

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import kotlin.js.ExperimentalWasmJsInterop

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport {
        App()
    }
    keepKeyboardFocusOnTheApp()
}

private fun keepKeyboardFocusOnTheApp(): Unit = js(
    """(function () {
        function focusCanvasIfNothingHasFocus() {
            var active = document.activeElement;
            if (active && active !== document.body && active !== document.documentElement) return;
            var elements = document.querySelectorAll('*');
            for (var i = 0; i < elements.length; i++) {
                var root = elements[i].shadowRoot;
                var canvas = root && root.querySelector('canvas');
                if (canvas) {
                    canvas.focus({ preventScroll: true });
                    return;
                }
            }
        }
        // the hidden input loses focus
        document.addEventListener('focusout', function (event) {
            if (!event.relatedTarget) setTimeout(focusCanvasIfNothingHasFocus, 0);
        });
        document.addEventListener('keydown', function (event) {
            if (event.key !== 'Tab') focusCanvasIfNothingHasFocus();
        }, true);
    })()""",
)
