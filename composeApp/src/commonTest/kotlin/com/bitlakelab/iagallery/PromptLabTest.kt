package com.bitlakelab.iagallery

import com.bitlakelab.iagallery.feature.promptlab.PromptTemplates
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.ui.promptlab.PromptLabViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PromptLabTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun templatesBuildThePrompt() {
        assertEquals("Hi there", PromptTemplates.freeForm.prompt("  Hi there "))
        assertEquals("Rewrite the following text in a formal tone:\n\nyo", PromptTemplates.rewriteTone.prompt("yo"))
        assertEquals("Rewrite the following text in a casual tone:\n\nyo", PromptTemplates.rewriteTone.prompt("yo", "Casual"))
        assertEquals("Write a Python code snippet to reverse a string.", PromptTemplates.codeSnippet.prompt("Reverse a string.", "Python"))
        assertTrue(PromptTemplates.summarize.prompt("text").startsWith("Summarize the following text as key bullet points"))
    }

    @Test
    fun runsOneTurnWithTheTemplateAndKeepsTheInputHistory() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val app = TestApp(backgroundScope).start()
        app.models.acceptLicense(app.catalog.entry("chat")!!)
        app.models.download(app.catalog.entry("chat")!!)
        val vm = PromptLabViewModel("chat", app.engines, app.models, app.catalog, app.settings, app.platform)
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }

        vm.selectTemplate(PromptTemplates.rewriteTone)
        vm.choose("Friendly")
        vm.setInput("Send the report now.")
        vm.run()
        vm.state.first { !it.running && it.stats != null }
        val s = vm.state.value
        assertEquals("Rewrite the following text in a friendly tone:\n\nSend the report now.", s.sentPrompt)
        assertTrue(s.output.contains("friendly tone"))
        assertNotNull(s.stats)

        vm.setInput("Second")
        vm.run()
        vm.state.first { !it.running && it.sentPrompt!!.endsWith("Second") && it.stats != null }
        assertEquals(listOf("Second", "Send the report now."), vm.history.value)
        // a new view model reads the history back
        val again = PromptLabViewModel("chat", app.engines, app.models, app.catalog, app.settings, app.platform)
        assertEquals(listOf("Second", "Send the report now."), again.history.value)
    }
}
