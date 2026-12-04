package com.annie.appianway.map

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap

internal actual fun ImageBitmap.markImmutable() {
    asSkiaBitmap().setImmutable()
}
