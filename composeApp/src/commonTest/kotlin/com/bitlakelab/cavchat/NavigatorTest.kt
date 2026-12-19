package com.bitlakelab.cavchat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class NavigatorTest {
    @Test
    fun sidebarPicksShowTheHomeAloneOrOneScreenOverIt() {
        val nav = Navigator(listOf(Route.Home, Route.CavCode, Route.CavCodeHost("h")))
        val home = nav.backStack.first()
        nav.showRoot(Route.Settings)
        assertEquals(listOf(Route.Home, Route.Settings), nav.backStack.toList())
        assertSame(home, nav.backStack.first())
        nav.showRoot(Route.Settings)
        assertEquals(listOf(Route.Home, Route.Settings), nav.backStack.toList())
        nav.showRoot(Route.Home)
        assertEquals(listOf(Route.Home), nav.backStack.toList())
        nav.showRoot(Route.CavCode)
        nav.go(Route.CavCodeHost("h"))
        assertEquals(3, nav.backStack.size)
    }
}
