package org.sonora.personal.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.SaveableStateHolder
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonora.personal.data.Container
import org.sonora.personal.state.Destination
import org.sonora.personal.state.NavEntry
import org.sonora.personal.state.NavState
import org.sonora.personal.state.app.ShellViewModel

/** The saved interface state of the window's entries is let go with them, also what an ended process left. */
class EntryScopesTest {
    private val container = Proxy.newProxyInstance(Container::class.java.classLoader, arrayOf(Container::class.java)) {
        _, method, _ -> error("not in this test: ${method.name}")
    } as Container

    /** A holder that only says which names it was told to let go. */
    private class Holder : SaveableStateHolder {
        val removed = ArrayList<Any>()

        @Composable
        override fun SaveableStateProvider(key: Any, content: @Composable () -> Unit) = content()

        override fun removeState(key: Any) {
            removed += key
        }
    }

    @Test fun whatAnEndedProcessSavedIsLetGo() {
        val shell = ShellViewModel(container)
        val holder = Holder()
        val mine = shell.session + "/4"
        // Restored with the window: two names of the process that ended, one of this one.
        val names = hashSetOf("0f00-ended/4", "0f00-ended/background:x", mine)
        EntryScopes(shell, holder, names)
        assertEquals(setOf("0f00-ended/4", "0f00-ended/background:x"), holder.removed.toSet())
        assertEquals(setOf(mine), names)
    }

    @Test fun anEntryLetGoTakesItsNameAlong() {
        val shell = ShellViewModel(container)
        val holder = Holder()
        val names = HashSet<String>()
        val scopes = EntryScopes(shell, holder, names)
        shell.owner(1L)
        shell.owner(9L)
        names += listOf(shell.session + "/1", shell.session + "/9")
        scopes.keep(NavState(current = NavEntry(1L, Destination.Home)), emptySet())
        assertEquals(listOf<Any>(shell.session + "/9"), holder.removed)
        assertEquals(setOf(shell.session + "/1"), names)
    }
}
