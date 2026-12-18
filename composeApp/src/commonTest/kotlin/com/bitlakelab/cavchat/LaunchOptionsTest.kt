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
        assertEquals(Route.Task("llm_chat", "gemma-3-1b-it"), o.route)
        assertEquals("Hi: there", o.prompt)
        assertEquals(EngineMode.Demo, o.engine)
        assertNull(o.source)
    }

    @Test
    fun parsesRoutes() {
        assertEquals(Route.Home, Routes.parse("home"))
        assertEquals(Route.Models(null), Routes.parse("models"))
        assertEquals(Route.Models("llm_chat"), Routes.parse("models:llm_chat"))
        assertEquals(Route.Task("llm_chat"), Routes.parse("task:llm_chat"))
        assertEquals(Route.Benchmark("smollm2-135m-instruct"), Routes.parse("benchmark:smollm2-135m-instruct"))
        assertNull(Routes.parse("nowhere"))
        assertEquals(listOf(Route.Home, Route.Settings), Routes.backStack(Route.Settings))
    }

    @Test
    fun thePromptIsTakenOnceByTheScreenTheLaunchOpened() {
        val r = LaunchRequests(LaunchOptions.parse(listOf("--cavchat-route=task:llm_chat", "--cavchat-prompt=Hello")))
        assertNull(r.takePrompt("llm_prompt_lab"))
        assertEquals("Hello", r.takePrompt("llm_chat"))
        assertNull(r.takePrompt("llm_chat"))
    }
}
