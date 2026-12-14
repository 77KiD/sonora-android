package org.sonora.personal.data.core

import androidx.annotation.StringRes
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.sonora.personal.data.Container
import org.sonora.personal.data.Messages
import org.sonora.personal.data.ToastMessage
import org.sonora.personal.data.UiText

/** The old `toast()` and `notice()`: what the data layer and the ViewModels say to the listener. The shell shows
 *  it; nothing here touches a window. It needs nothing of the container, and takes it only so that every
 *  repository is made the same way. */
internal class MessageBus(@Suppress("UNUSED_PARAMETER") c: Container) : Messages {
    // Nothing is replayed: a toast raised while no window collects is dropped, as the old `if (alive)` dropped
    // it. A burst keeps its newest sixteen.
    private val raised = MutableSharedFlow<ToastMessage>(
        replay = 0, extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val line = MutableStateFlow<UiText?>(null)

    override val toasts: SharedFlow<ToastMessage> = raised.asSharedFlow()
    override val notice: StateFlow<UiText?> = line.asStateFlow()

    override fun toast(text: UiText, long: Boolean) {
        raised.tryEmit(ToastMessage(text, long))
    }

    override fun toast(@StringRes id: Int, vararg args: Any) = toast(UiText.Res(id, args.toList()), true)

    override fun notice(text: UiText?) {
        line.value = text
    }
}
