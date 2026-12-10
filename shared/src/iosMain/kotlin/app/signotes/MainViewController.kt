package app.signotes

import androidx.compose.ui.window.ComposeUIViewController
import app.signotes.state.AppGraph
import platform.UIKit.UIViewController

/** Called from Swift (iosApp/ContentView.swift). */
fun MainViewController(): UIViewController = ComposeUIViewController { App() }

/** Called from Swift when the app moves to the background, so ink is written. */
fun saveNow() = AppGraph.state.flushAllAsync()
