package com.bitlakelab.cavchat

import com.bitlakelab.cavchat.platform.PageNavigation.Block
import com.bitlakelab.cavchat.platform.PageNavigation.Follow
import com.bitlakelab.cavchat.platform.PageNavigation.OpenInBrowser
import com.bitlakelab.cavchat.platform.isWebAddress
import com.bitlakelab.cavchat.platform.pageNavigation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageNavigationTest {
    private val preview = "http://127.0.0.1:5173/"

    @Test
    fun aPageMovesWithinItsAddress() {
        assertEquals(Follow, pageNavigation(preview, preview))
        assertEquals(Follow, pageNavigation("${preview}about.html?x=1#top", preview, userClick = true))
        assertEquals(Follow, pageNavigation("blob:${preview}9b1d", preview))
        assertEquals(Follow, pageNavigation("about:blank", preview))
    }

    @Test
    fun elsewhereOpensInTheBrowserOnlyWhenTheUserClicked() {
        assertEquals(OpenInBrowser, pageNavigation("https://example.com/", preview, userClick = true))
        assertEquals(Block, pageNavigation("https://example.com/", preview))
        // another server of this computer is elsewhere too
        assertEquals(Block, pageNavigation("http://127.0.0.1:8080/", preview))
        assertEquals(Block, pageNavigation("blob:https://example.com/9b1d", preview))
    }

    @Test
    fun aPrefixEndsWhereAPartOfTheAddressDoes() {
        val noSlash = "http://127.0.0.1:80"
        assertEquals(Follow, pageNavigation(noSlash, noSlash))
        assertEquals(Follow, pageNavigation("$noSlash/a", noSlash))
        assertEquals(Follow, pageNavigation("$noSlash?a", noSlash))
        assertEquals(Block, pageNavigation("http://127.0.0.1:8080/", noSlash))
        assertEquals(Block, pageNavigation("http://127.0.0.1:80@example.com/", noSlash))
    }

    @Test
    fun withoutALimitEveryWebAddressIsFollowed() {
        assertEquals(Follow, pageNavigation("https://example.com/", userClick = true))
        assertEquals(Follow, pageNavigation("HTTP://example.com/"))
    }

    @Test
    fun filesAndAppsAreOutOfReachOfAWebPage() {
        for (click in listOf(true, false)) {
            assertEquals(Block, pageNavigation("file:///etc/hosts", userClick = click, from = "http://127.0.0.1:5173/"))
            assertEquals(Block, pageNavigation("file:///etc/hosts", preview, userClick = click, from = preview))
            assertEquals(Block, pageNavigation("mailto:a@example.com", userClick = click))
            assertEquals(Block, pageNavigation("javascript:alert(1)", userClick = click))
            assertEquals(Block, pageNavigation("data:text/html,hi", userClick = click))
        }
        // a skill's page, itself a file, may use its other pages
        assertEquals(Follow, pageNavigation("file:///skills/a/scripts/b.html", from = "file:///skills/a/scripts/index.html"))
    }

    @Test
    fun onlyWebAddressesGoToTheBrowser() {
        assertTrue(isWebAddress("https://example.com/"))
        assertTrue(isWebAddress("HTTP://example.com/"))
        for (url in listOf("file:///etc/hosts", "mailto:a@example.com", "example.com", "")) assertFalse(isWebAddress(url), url)
    }
}
