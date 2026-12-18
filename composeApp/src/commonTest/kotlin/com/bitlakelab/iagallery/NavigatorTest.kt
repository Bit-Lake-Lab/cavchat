package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.tasks.TaskId
import com.bitlakelab.iagallery.ui.shell.routeForChat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class NavigatorTest {
    @Test
    fun sidebarPicksShowTheHomeAloneOrOneScreenOverIt() {
        val nav = Navigator(listOf(Route.Home, Route.Models(), Route.ModelInfo("m")))
        val home = nav.backStack.first()
        nav.showRoot(Route.Settings)
        assertEquals(listOf(Route.Home, Route.Settings), nav.backStack.toList())
        assertSame(home, nav.backStack.first())
        nav.showRoot(Route.Settings)
        assertEquals(listOf(Route.Home, Route.Settings), nav.backStack.toList())
        nav.showRoot(Route.Home)
        assertEquals(listOf(Route.Home), nav.backStack.toList())
        nav.showRoot(Route.Explore)
        nav.go(Route.Task(TaskId.LLM_ASK_IMAGE))
        assertEquals(3, nav.backStack.size)
    }

    @Test
    fun chatsOpenInTheirScreen() {
        assertEquals(Route.Home, routeForChat(TaskId.LLM_CHAT))
        assertEquals(Route.Task(TaskId.LLM_AGENT_CHAT), routeForChat(TaskId.LLM_AGENT_CHAT))
        assertEquals(Route.Explore, Routes.parse("explore"))
    }
}
