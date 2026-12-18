package com.bitlakelab.iagallery

import com.bitlakelab.cavs.mesh.ChatEvent
import com.bitlakelab.cavs.mesh.ChatRequest
import com.bitlakelab.cavs.mesh.ChatResponse
import com.bitlakelab.cavs.mesh.Timings
import com.bitlakelab.cavs.mesh.ToolCall
import com.bitlakelab.iagallery.engine.DemoMeshClient
import com.bitlakelab.iagallery.engine.MeshClient
import com.bitlakelab.iagallery.engine.RuntimeSupport
import com.bitlakelab.iagallery.feature.actions.MobileActions
import com.bitlakelab.iagallery.feature.chat.ConversationStore
import com.bitlakelab.iagallery.feature.chat.MessageRole
import com.bitlakelab.iagallery.feature.garden.GardenItem
import com.bitlakelab.iagallery.feature.garden.GardenTools
import com.bitlakelab.iagallery.feature.garden.Seed
import com.bitlakelab.iagallery.feature.garden.TinyGarden
import com.bitlakelab.iagallery.models.ModelHost
import com.bitlakelab.iagallery.platform.ActionOutcome
import com.bitlakelab.iagallery.platform.PlatformActions
import com.bitlakelab.iagallery.platform.icsEvent
import com.bitlakelab.iagallery.ui.garden.TinyGardenViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private class Recorder : PlatformActions {
    val did = mutableListOf<String>()
    override fun openUrl(url: String): Boolean { did += url; return true }
    override fun flashlight(on: Boolean): ActionOutcome { did += "flashlight $on"; return ActionOutcome(true, "ok") }
    override fun createContact(firstName: String, lastName: String, phone: String, email: String): ActionOutcome {
        did += "contact $firstName $lastName $phone $email"; return ActionOutcome(true, "ok")
    }
    override fun createCalendarEvent(title: String, start: LocalDateTime): ActionOutcome { did += "event $title $start"; return ActionOutcome(true, "ok") }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FunctionTasksTest {
    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val fixedClock = object : kotlin.time.Clock {
        override fun now() = Instant.parse("2026-12-17T19:06:29Z")
    }

    @Test
    fun mobileActionsDoWhatTheModelCalls() {
        val r = Recorder()
        val ma = MobileActions(r, fixedClock)
        assertEquals(7, ma.specs.size)
        assertTrue(ma.systemPrompt().startsWith("You are a model that can do function calling with the following functions\nCurrent date and time given in YYYY-MM-DDTHH:MM:SS format: 2026-12-"))
        assertTrue(ma.systemPrompt().contains("\nDay of week is "))

        assertTrue(ma.call("turn_on_flashlight", "{}").text.contains("success"))
        ma.call("create_contact", """{"first_name":"John","last_name":"Smith","phone_number":"123 456 7890","email":"js@example.com"}""")
        ma.call("create_calendar_event", """{"title":"team meeting","datetime":"2026-12-18T14:30:00"}""")
        ma.call("send_email", """{"to":"js@example.com","subject":"Meeting"}""")
        ma.call("show_map", """{"query":"Googleplex"}""")
        assertEquals(
            listOf(
                "flashlight true", "contact John Smith 123 456 7890 js@example.com", "event team meeting 2026-12-18T14:30",
                "mailto:js%40example.com?subject=Meeting&body=", "https://maps.google.com/maps?q=Googleplex",
            ),
            r.did,
        )
        // what the platform cannot do comes back as an error, with a card that says why
        val wifi = ma.call("open_wifi_settings", "{}")
        assertTrue(wifi.text.contains("error") && wifi.card!!.text!!.contains("Wi-Fi"))
        assertTrue(ma.call("create_calendar_event", """{"title":"x","datetime":"tomorrow"}""").text.contains("error"))
    }

    @Test
    fun calendarFilesAreValid() {
        val ics = icsEvent("team meeting, weekly", LocalDateTime.parse("2026-12-18T14:30:00"))
        assertTrue(ics.contains("DTSTART:20261218T143000\r\nDTEND:20261218T153000\r\nSUMMARY:team meeting\\, weekly"))
    }

    @Test
    fun theGardenFollowsGallerysRules() = runTest {
        val g = TinyGarden(stepMs = 0)
        assertTrue(g.use(GardenItem.Daisy, listOf(1)).contains("locked"))
        assertEquals("planted sunflower in plots 1, 2, 3", g.use(GardenItem.Sunflower, listOf(1, 2, 3, 12)))
        assertEquals("nothing to do on plots 1", g.use(GardenItem.Sunflower, listOf(1)))
        g.use(GardenItem.Water, listOf(1, 2, 3))
        assertFalse(g.state.value.plots[0].grown)
        g.use(GardenItem.Water, listOf(1, 2, 3))
        assertTrue(g.state.value.plots.take(3).all { it.grown })
        g.use(GardenItem.Harvest, listOf(1, 2, 3))
        assertEquals(3, g.state.value.harvested[Seed.Sunflower])
        assertTrue(g.state.value.plots.all { it.seed == null })
        // two more grown sunflowers reach the goal and unlock daisies
        g.use(GardenItem.Sunflower, listOf(4, 5)); g.use(GardenItem.Water, listOf(4, 5)); g.use(GardenItem.Water, listOf(4, 5))
        g.use(GardenItem.Harvest, listOf(4, 5))
        assertTrue(Seed.Daisy in g.state.value.unlocked)
        assertEquals("Daisy seeds unlocked!", g.state.value.message)
    }

    @Test
    fun gardenToolsTakeThePlotsAsTheModelWritesThem() = runTest {
        val g = TinyGarden(stepMs = 0)
        val tools = GardenTools(g)
        assertTrue(tools.call("plant_seed", """{"seed":"sunflower","plots":[7,8,9]}""").text.contains("success"))
        tools.call("waterPlots", """{"plots":"7, 8"}""")
        assertEquals(listOf(1, 1, 0), g.state.value.plots.drop(6).map { it.stage })
        assertTrue(tools.systemPrompt().endsWith("Here is the info about user's last action:\n- plots: 7, 8\n- action: water"))
        assertTrue(tools.call("plant_seed", """{"seed":"tulip","plots":[1]}""").text.contains("no seed"))
        // a seed with a word around it, and no seed at all (the selected one)
        tools.call("plant_seed", """{"seed":"da sunflower","plots":[1]}""")
        tools.call("plant_seed", """{"plots":[2]}""")
        assertEquals(listOf(Seed.Sunflower, Seed.Sunflower), g.state.value.plots.take(2).map { it.seed })
    }

    @Test
    fun tinyGardenSendsOneCommandAndPlaysTheCalls() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val requests = mutableListOf<ChatRequest>()
        val demo = DemoMeshClient(null, 1, 1)
        val runtime = object : MeshClient by demo {
            override val kind = "mesh"
            override fun chatStream(model: String, request: ChatRequest): Flow<ChatEvent> {
                requests += request
                val call = if (requests.size == 1) ToolCall("c1", "plant_seed", """{"seed":"sunflower","plots":[1,2,3]}""")
                else ToolCall("c2", "water_plots", """{"plots":[1,2,3]}""")
                return flowOf(
                    ChatEvent.Done(
                        ChatResponse("", null, listOf(call), "tool_calls", 10, 5, Timings(0, 1, 1, 1, 10.0, 10.0, 0), "native", "cpu", "{}"),
                    ),
                )
            }
        }
        val app = TestApp(backgroundScope, runtime = { runtime }).start()
        app.models.download(app.catalog.entry("garden")!!)
        val vm = TinyGardenViewModel(
            "garden", app.engines, app.models, app.catalog, app.settings, ConversationStore(app.platform), null, RuntimeSupport(),
            TinyGarden(stepMs = 0),
        )
        vm.host.readiness.first { it is ModelHost.Readiness.Ready }
        vm.send("Plant sunflowers in the top row")
        vm.busy.first { !it }
        vm.send("Water them")
        vm.busy.first { !it }
        assertEquals(listOf(1, 1, 1), vm.garden.state.value.plots.take(3).map { it.stage })
        // each request holds the system prompt and only the command
        assertEquals(listOf(2, 2), requests.map { it.messages.size })
        assertEquals(listOf("water_plots", "plant_seed", "harvest_plots"), requests[0].tools.map { it.name })
        assertEquals(
            listOf(MessageRole.User, MessageRole.Assistant, MessageRole.Tool, MessageRole.User, MessageRole.Assistant, MessageRole.Tool),
            vm.conversation.value.messages.map { it.role },
        )
    }
}
