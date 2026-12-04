@file:OptIn(ExperimentalWasmJsInterop::class)

package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlin.js.ExperimentalWasmJsInterop

@Composable
actual fun rememberTextFileSaver(onResult: (SavedFile) -> Unit): (suggestedName: String, text: String) -> Unit {
    val callback by rememberUpdatedState(onResult)
    return remember {
        { suggestedName, text ->
            callback(
                if (downloadTextFile(suggestedName, text)) SavedFile.Saved(suggestedName)
                else SavedFile.Failed("This browser would not download the file."),
            )
        }
    }
}

private fun downloadTextFile(name: String, text: String): Boolean = js(
    """(function () {
        try {
            var blob = new Blob([text], { type: 'application/json' });
            var url = URL.createObjectURL(blob);
            var link = document.createElement('a');
            link.href = url;
            link.download = name;
            link.style.display = 'none';
            document.body.appendChild(link);
            link.click();
            setTimeout(function () {
                if (link.parentNode) link.parentNode.removeChild(link);
                URL.revokeObjectURL(url);
            }, 2000);
            return true;
        } catch (problem) {
            return false;
        }
    })()""",
)
