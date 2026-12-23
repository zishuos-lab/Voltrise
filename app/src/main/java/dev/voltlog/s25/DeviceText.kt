package dev.voltlog.s25

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

// Only app-authored copy. Never rewrite a device name, city or charger label.
@Composable
internal fun deviceText(text: String): String =
    if (LocalConfiguration.current.smallestScreenWidthDp >= 600) text.replace("手机","平板") else text
