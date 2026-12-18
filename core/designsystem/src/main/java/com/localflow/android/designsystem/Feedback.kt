package com.localflow.android.designsystem

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import com.localflow.android.model.UiMessage
import com.localflow.android.model.UiMessageKind

val LocalLfSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }

@Composable
fun LfMessageEffect(message: UiMessage?, onShown: () -> Unit) {
    val host = LocalLfSnackbarHostState.current
    LaunchedEffect(message?.id, message?.text) {
        if (message != null) {
            host?.showSnackbar(
                message = message.text,
                duration = if (message.kind == UiMessageKind.ERROR) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            onShown()
        }
    }
}
