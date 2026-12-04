package com.annie.appianway.platform

import androidx.compose.runtime.Composable

sealed interface SavedFile {
    class Saved(val name: String) : SavedFile

    class Failed(val reason: String) : SavedFile
}

@Composable
expect fun rememberTextFileSaver(onResult: (SavedFile) -> Unit): (suggestedName: String, text: String) -> Unit
