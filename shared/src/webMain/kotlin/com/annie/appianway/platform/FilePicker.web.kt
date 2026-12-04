@file:OptIn(ExperimentalWasmJsInterop::class)

package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlin.js.ExperimentalWasmJsInterop

@Composable
actual fun rememberTextFilePicker(maxBytes: Int, onPicked: (PickedFile) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onPicked)
    val limit by rememberUpdatedState(maxBytes)
    return remember {
        {
            val allowed = limit
            openFileDialog(allowed) { name, text, error ->
                callback(
                    when {
                        text != null -> PickedFile.Text(name, text)
                        error == TOO_LARGE -> PickedFile.TooLarge(name, allowed)
                        else -> fileNotReadable(name, error)
                    },
                )
            }
        }
    }
}

private const val TOO_LARGE = "too-large"

private fun openFileDialog(maxBytes: Int, onResult: (name: String, text: String?, error: String?) -> Unit): Unit = js(
    """(function () {
        var input = document.createElement('input');
        input.type = 'file';
        input.style.display = 'none';
        function done() {
            if (input.parentNode) input.parentNode.removeChild(input);
        }
        input.addEventListener('change', function () {
            var file = input.files && input.files[0];
            done();
            if (!file) return;
            if (file.size > maxBytes) {
                onResult(file.name, null, 'too-large');
                return;
            }
            file.arrayBuffer().then(function (buffer) {
                var bytes = new Uint8Array(buffer);
                var encoding = 'utf-8';
                if (bytes.length >= 2 && bytes[0] === 0xFF && bytes[1] === 0xFE) encoding = 'utf-16le';
                else if (bytes.length >= 2 && bytes[0] === 0xFE && bytes[1] === 0xFF) encoding = 'utf-16be';
                return new TextDecoder(encoding).decode(bytes);
            }).then(function (text) {
                onResult(file.name, text, null);
            }, function (problem) {
                onResult(file.name, null, String((problem && problem.message) || problem || ''));
            });
        });
        input.addEventListener('cancel', done);
        document.body.appendChild(input);
        input.click();
    })()""",
)
