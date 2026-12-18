package com.zirakusa.walkie.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFF00BFA5)
val Talk = Color(0xFFFF6D00)

@Composable
fun WalkieTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(primary = Accent, onPrimary = Color(0xFF00201B), secondary = Talk,
        background = Color(0xFF0E1416), surface = Color(0xFF0E1416), surfaceVariant = Color(0xFF1C2629)),
    content = content,
)

/** The languages of the first screen, each in its own name. */
val LANGUAGE_NAMES = listOf("es" to "Español", "en" to "English", "pt" to "Português")
