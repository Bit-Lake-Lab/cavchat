package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.settings.EngineMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LaunchOptionsTest {
    @Test
    fun parsesArguments() {
        val o = LaunchOptions.parse(
            listOf("/path/CavChat", "--cavchat-route=task:llm_chat:gemma-3-1b-it", "--cavchat-prompt=Hi: there", "--cavchat-engine=demo", "-NSFoo", "x"),
        )
        // the former feature routes open the chat, with their model
        assertEquals(Route.Home, o.route)
        assertEquals("gemma-3-1b-it", o.model)
        assertEquals("Hi: there", o.prompt)
        assertEquals(EngineMode.Demo, o.engine)
        assertNull(o.source)
        assertEquals("other", LaunchOptions.parse(listOf("--cavchat-route=home", "--cavchat-model=other")).model)
    }

    @Test
    fun parsesRoutes() {
        assertEquals(Route.Home, Routes.parse("home"))
        assertEquals(Route.Home, Routes.parse("task:llm_chat"))
        assertEquals(Route.Settings, Routes.parse("settings"))
        assertEquals(Route.CavCodeSession("h", "s"), Routes.parse("cavcode:h:s"))
        assertNull(Routes.parse("explore"))
        assertNull(Routes.parse("benchmark"))
        assertEquals(listOf(Route.Home, Route.Settings), Routes.backStack(Route.Settings))
    }

    @Test
    fun thePromptIsTakenOnce() {
        val r = LaunchRequests(LaunchOptions.parse(listOf("--cavchat-route=task:llm_chat", "--cavchat-prompt=Hello")))
        assertEquals("Hello", r.takePrompt())
        assertNull(r.takePrompt())
        assertNull(LaunchRequests(LaunchOptions()).takePrompt())
    }
}
