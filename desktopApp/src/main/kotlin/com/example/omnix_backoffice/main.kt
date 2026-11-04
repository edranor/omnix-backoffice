package com.example.omnix_backoffice

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "omnix-backoffice",
    ) {
        App()
    }
}