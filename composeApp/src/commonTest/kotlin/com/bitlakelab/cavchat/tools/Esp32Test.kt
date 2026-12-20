package com.bitlakelab.cavchat.tools

import com.bitlakelab.cavchat.tools.esp32.BoardLook
import com.bitlakelab.cavchat.tools.esp32.Esp32Bundle
import com.bitlakelab.cavchat.tools.esp32.Esp32Commands
import com.bitlakelab.cavchat.tools.esp32.Esp32Event
import com.bitlakelab.cavchat.tools.esp32.Esp32Json
import com.bitlakelab.cavchat.tools.esp32.Esp32Run
import com.bitlakelab.cavchat.tools.esp32.Esp32Runner
import com.bitlakelab.cavchat.tools.esp32.Esp32Step
import com.bitlakelab.cavchat.tools.esp32.Esp32Task
import com.bitlakelab.cavchat.tools.esp32.Esp32Wizard
import com.bitlakelab.cavchat.tools.esp32.HostOs
import com.bitlakelab.cavchat.tools.esp32.SimulatedBoard
import com.bitlakelab.cavchat.tools.esp32.SystemState
import com.bitlakelab.cavchat.tools.esp32.WifiMode
import com.bitlakelab.cavchat.tools.esp32.compareVersions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class Esp32Test {
    // ---- what the tool writes (APP.md's own examples) -----------------------------------------

    @Test
    fun parsesTheContractsExamples() {
        val ports = Esp32Json.parse(
            """{"event":"ports","ports":[{"port":"/dev/cu.usbserial-56230156001","usb":{"vid":"10c4","pid":"ea60","manufacturer":"Silicon Labs","product":"CP2102N USB to UART Bridge Controller","serial":"56230156001"},"likely":true}]}""",
        )
        assertIs<Esp32Event.Ports>(ports)
        assertEquals("/dev/cu.usbserial-56230156001", ports.ports.single().port)
        assertTrue(ports.ports.single().likely)
        assertEquals("CP2102N USB to UART Bridge Controller", ports.ports.single().label)

        val blank = Esp32Json.parse(
            """{"event":"board","port":"/dev/cu.x","chip":"esp32","revision":"3.0","flash_size":4194304,"psram":false,"mac":"08:b6:1f:c2:11:00","features":["WiFi","BT"],"supported":true,"system":null}""",
        )
        assertIs<Esp32Event.Board>(blank)
        assertNull(blank.board.system)
        assertNull(blank.board.status)
        assertEquals(4194304L, blank.board.flashSize)
        assertEquals(listOf("WiFi", "BT"), blank.board.features)

        val status = Esp32Json.parse(
            """{"event":"status","status":{"firmware":"0.2.0","chip":"esp32","model":{"id":"ade1","name":"quijote-260k","signer":"CavChat","tensors":47,"bytes":329952,"trained_context":512},"engine":{"context":25,"threads":2},"heap":{"used":1,"free":152000,"total":248000},"store":{"free":1638400,"tensors":62},"sampler":{"temp":0.8},"wifi":{"mode":"ap","ssid":null,"ip":null,"ap_on":true,"ap_ssid":"CavChat-ESP32-1100","ap_clients":0,"ap_password":"pw"},"job":null}}""",
        )
        assertIs<Esp32Event.Status>(status)
        assertEquals("quijote-260k", status.status.model?.name)
        assertEquals(25, status.status.context)
        assertEquals(152000L, status.status.heapFree)
        assertEquals(1638400L, status.status.storeFree)
        assertEquals("CavChat-ESP32-1100", status.status.wifi?.apSsid)
        assertEquals("pw", status.status.wifi?.apPassword)
        assertNull(status.status.wifi?.ssid)

        val progress = Esp32Json.parse("""{"event":"progress","phase":"send","done":131072,"total":329952,"tensors_done":12,"tensors_total":47}""")
        assertEquals(Esp32Event.Progress("send", 131072, 329952, 12, 47), progress)

        val models = Esp32Json.parse(
            """{"event":"models","running":"ade172de","store":[{"id":"quijote-260k","version":2,"manifest":"ade172de","bytes":329952,"whole":true}],"catalog":[{"id":"quijote-260k","name":"Quijote 260K","description":"d","language":"es","version":2,"manifest":"m","bytes":329952,"license":"l","sample_prompt":"En un lugar de la Mancha","fits":true,"context":25,"installed":true,"update":false}]}""",
        )
        assertIs<Esp32Event.Models>(models)
        assertEquals("ade172de", models.running)
        assertEquals("En un lugar de la Mancha", models.catalog.single().samplePrompt)
        assertTrue(models.catalog.single().installed)
        assertTrue(models.store.single().whole)

        val done = Esp32Json.parse("""{"event":"done","tokens":49,"first_ms":470,"ms":2093,"tok_s":29.6,"context":65,"stopped":false}""")
        assertIs<Esp32Event.Done>(done)
        assertEquals(29.6, done.ask?.tokensPerSecond)
        assertEquals(65, done.ask?.context)

        val installed = Esp32Json.parse("""{"event":"done","model":{"id":"quijote-260k","version":2,"manifest":"x"},"sent_bytes":329952,"seconds":11.3,"status":{"firmware":"0.2.0"}}""")
        assertIs<Esp32Event.Done>(installed)
        assertEquals("quijote-260k", installed.model)
        assertNull(installed.ask)

        assertEquals(Esp32Event.Error("no_board", "no ESP32 serial port found: plug the board in"), Esp32Json.parse("""{"event":"error","code":"no_board","message":"no ESP32 serial port found: plug the board in"}"""))
        assertEquals(Esp32Event.Token(" de la Mancha"), Esp32Json.parse("""{"event":"token","text":" de la Mancha"}"""))
        val nets = Esp32Json.parse("""{"event":"networks","networks":[{"ssid":"Casa","rssi":-52,"secure":true},{"rssi":-1}]}""")
        assertIs<Esp32Event.Networks>(nets)
        assertEquals("Casa", nets.networks.single().ssid)
    }

    @Test
    fun parsesWhatContractOneAddedLater() {
        val models = Esp32Json.parse(
            """{"event":"models","running":"ade1","store_free":1478464,"ram_budget":120000,"store":[{"id":"quijote-260k","name":"quijote-260k","version":2,"manifest":"ade1","bytes":329952,"whole":true,"running":true},{"id":"old","name":"old","version":null,"manifest":"x","bytes":1,"whole":true,"running":false}],"catalog":[]}""",
        )
        assertIs<Esp32Event.Models>(models)
        assertEquals(1478464L, models.storeFree)
        assertEquals(120000L, models.ramBudget)
        assertTrue(models.store.first().running)
        assertNull(models.store.last().version)
        val rolled = Esp32Json.parse("""{"event":"done","tokens":96,"prompt_tokens":16,"tok_s":17.5,"context":28,"finish":"length","stopped":false,"rolled":4}""")
        assertIs<Esp32Event.Done>(rolled)
        assertEquals(4, rolled.ask?.rolled)
        assertEquals(false, rolled.ask?.stopped)
        val stopped = Esp32Json.parse("""{"event":"done","tokens":7,"prompt_tokens":16,"tok_s":30.1,"heap":17000,"finish":"cancel","context":25}""")
        assertIs<Esp32Event.Done>(stopped)
        assertEquals(true, stopped.ask?.stopped)
        assertEquals(16, stopped.ask?.promptTokens)
        assertEquals("cancel", stopped.ask?.finish)
        val flashed = Esp32Json.parse("""{"event":"done","system":{"name":"CavChat","firmware":"0.2.0"},"seconds":35.2,"status":{"firmware":"0.2.0"}}""")
        assertIs<Esp32Event.Done>(flashed)
        assertEquals(35.2, flashed.seconds)
        assertNull(flashed.ask)
    }

    @Test
    fun wifiModesAreTheFirmwaresWords() {
        assertEquals(WifiMode.Network, WifiMode.parse("sta"))
        assertEquals(WifiMode.Network, WifiMode.parse("station"))
        assertEquals(WifiMode.NetworkAndOwn, WifiMode.parse("sta+ap"))
        assertEquals(WifiMode.Own, WifiMode.parse("ap"))
        assertEquals(WifiMode.Off, WifiMode.parse("off"))
        assertNull(WifiMode.parse("mesh"))
        assertNull(WifiMode.parse(null))
        val joined = Esp32Json.parse("""{"event":"done","wifi":{"mode":"sta","ssid":"Guara","ip":"192.168.0.66","rssi":-64,"ap_on":false}}""")
        assertIs<Esp32Event.Done>(joined)
        assertTrue(joined.wifi!!.onNetwork)
        assertEquals("192.168.0.66", joined.wifi.ip)
        assertFalse(joined.wifi.trying)
        // a saved network without an address is one the board is still trying
        val trying = Esp32Json.parse("""{"event":"status","status":{"wifi":{"mode":"sta+ap","ssid":"Guara","ip":null,"ap_on":true,"ap_ssid":"CavChat-ESP32-1100"}}}""")
        assertIs<Esp32Event.Status>(trying)
        assertFalse(trying.status.wifi!!.onNetwork)
        assertTrue(trying.status.wifi.trying)
        // a mode without a network's name is neither
        val odd = Esp32Json.parse("""{"event":"done","wifi":{"mode":"sta","ssid":null}}""")
        assertIs<Esp32Event.Done>(odd)
        assertFalse(odd.wifi!!.onNetwork)
        assertFalse(odd.wifi.trying)
    }

    @Test
    fun unknownFieldsEventsAndLinesAreIgnored() {
        assertEquals(Esp32Event.Phase("erase"), Esp32Json.parse("""{"event":"phase","phase":"erase","new_field":{"a":[1,2]},"n":1.5}"""))
        assertNull(Esp32Json.parse("""{"event":"log","text":"hello"}"""))
        assertNull(Esp32Json.parse("""{"phase":"erase"}"""))
        assertNull(Esp32Json.parse("not json"))
        assertNull(Esp32Json.parse(""))
        assertNull(Esp32Json.parse("[1,2]"))
        // a field of another type than expected is as good as absent
        val p = Esp32Json.parse("""{"event":"progress","phase":"write","done":"lots","total":10}""")
        assertEquals(Esp32Event.Progress("write", 0, 10, null, null), p)
    }

    @Test
    fun commandsFollowTheContract() {
        assertEquals(listOf("ports", "--json"), Esp32Commands.ports())
        assertEquals(listOf("flash", "--json", "--port", "p", "--firmware", "/f", "--erase-all"), Esp32Commands.flash("p", "/f", eraseAll = true))
        assertEquals(listOf("flash", "--json", "--port", "p", "--firmware", "/f"), Esp32Commands.flash("p", "/f", eraseAll = false))
        assertEquals(listOf("install", "stories260K", "--json", "--port", "p", "--hub", "/h", "--erase"), Esp32Commands.install("p", "stories260K", "/h", erase = true))
        // a prompt that looks like an option stays the prompt
        assertEquals(listOf("ask", "--json", "--port", "p", "--", "--help me"), Esp32Commands.ask("p", "--help me"))
        assertEquals(listOf("wifi", "--json", "--port", "p", "--ssid", "Casa", "--password-stdin"), Esp32Commands.wifiJoin("p", "Casa"))
        assertEquals(listOf("wifi", "--json", "--port", "p", "--ap", "off"), Esp32Commands.accessPoint("p", false))
        assertTrue(compareVersions("0.1.9", "0.2.0") < 0)
        assertTrue(compareVersions("0.10.0", "0.2.0") > 0)
        assertEquals(0, compareVersions("v0.2.0", "0.2.0"))
        assertEquals("an ESP32-S3", Esp32Wizard.chipName("esp32s3"))
        assertEquals("an ESP32", Esp32Wizard.chipName("esp32"))
        assertEquals("an ESP32-C3", Esp32Wizard.chipName("ESP32-C3"))
    }

    // ---- the wizard over a simulated board ----------------------------------------------------

    /**
     * Where the wizard's commands run: on the test's clock but not background work (which
     * advanceUntilIdle does not wait for), and cancelled when the test ends.
     */
    private fun TestScope.work(): CoroutineScope =
        CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()).also { s ->
            backgroundScope.launch {
                try {
                    awaitCancellation()
                } finally {
                    s.cancel()
                }
            }
        }

    private fun TestScope.wizard(board: SimulatedBoard, host: HostOs = HostOs.Mac): Esp32Wizard =
        Esp32Wizard(Esp32Bundle(board, "/app/esp32/firmware", "/app/esp32/models", SimulatedBoard.FIRMWARE, host), work())

    private fun SimulatedBoard.commands() = calls.map { it.first.first() }

    @Test
    fun aFreshBoardGetsTheSystemAndAModel() = runTest {
        val board = SimulatedBoard(system = null, stepMs = 50)
        val w = wizard(board)
        assertEquals(BoardLook.Unplugged, w.state.value.look)
        w.lookAtPorts()
        advanceUntilIdle()
        val found = w.state.value
        assertEquals(board.port, found.port)
        assertEquals(SystemState.None, found.systemState)
        assertEquals(Esp32Step.System, found.step)
        assertEquals(BoardLook.Connected, found.look)
        assertNull(found.problem)

        w.installSystem()
        runCurrent()
        assertIs<Esp32Task.Flashing>(w.state.value.task)
        assertEquals(BoardLook.Working, w.state.value.look)
        advanceUntilIdle()
        val flash = board.calls.first { it.first.first() == "flash" }.first
        assertContains(flash, "--erase-all")
        assertEquals("/app/esp32/firmware", flash[flash.indexOf("--firmware") + 1])
        val after = w.state.value
        assertEquals(SystemState.Current, after.systemState)
        assertEquals(Esp32Step.Model, after.step)
        assertEquals(listOf("quijote-260k", "stories260K"), after.catalog?.map { it.id })
        assertEquals("quijote-260k", after.selected)
        assertEquals("/app/esp32/models", board.calls.last().first.let { it[it.indexOf("--hub") + 1] })

        w.select("stories260K")
        w.installModel()
        runCurrent()
        assertIs<Esp32Task.Installing>(w.state.value.task)
        advanceUntilIdle()
        // the first model on an empty store erases it first
        assertContains(board.calls.first { it.first.first() == "install" }.first, "--erase")
        val ready = w.state.value
        assertNull(ready.task)
        assertNull(ready.problem)
        assertEquals("stories260K", ready.runningId)
        assertEquals("Once upon a time", ready.runningModel?.samplePrompt)
        assertEquals(Esp32Step.Try, ready.step)
        assertEquals(BoardLook.Ready, ready.look)
        assertEquals(listOf("ports", "probe", "flash", "models", "install", "models"), board.commands())
    }

    @Test
    fun anOlderSystemIsUpdatedAndKeepsItsModels() = runTest {
        val board = SimulatedBoard(system = "0.1.0", store = mutableSetOf("quijote-260k"), running = "quijote-260k", stepMs = 50)
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        assertEquals(SystemState.Older, w.state.value.systemState)
        assertEquals(Esp32Step.System, w.state.value.step)
        // no models listed for a system older than the app's
        assertEquals(listOf("ports", "probe"), board.commands())

        w.installSystem()
        runCurrent()
        assertEquals(true, (w.state.value.task as? Esp32Task.Flashing)?.update)
        advanceUntilIdle()
        assertFalse("--erase-all" in board.calls.first { it.first.first() == "flash" }.first)
        assertEquals(Esp32Step.Try, w.state.value.step)
        assertEquals("quijote-260k", w.state.value.runningId)
    }

    @Test
    fun aBoardWithTheSystemAndAModelGoesStraightToTryIt() = runTest {
        val board = SimulatedBoard(store = mutableSetOf("quijote-260k", "stories260K"), running = "quijote-260k")
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        val s = w.state.value
        assertEquals(Esp32Step.Try, s.step)
        assertEquals("quijote-260k", s.selected)
        // another model the store holds is a switch, not an install
        w.changeModel()
        assertEquals(Esp32Step.Model, w.state.value.step)
        w.select("stories260K")
        w.installModel()
        advanceUntilIdle()
        assertEquals("use", board.calls.last { it.first.first() != "models" }.first.first())
        assertEquals("stories260K", w.state.value.runningId)
        assertEquals(Esp32Step.Try, w.state.value.step)
    }

    @Test
    fun noBoard() = runTest {
        val board = SimulatedBoard(plugged = false)
        val w = wizard(board)
        assertFalse(w.state.value.searched)
        w.lookAtPorts()
        advanceUntilIdle()
        val s = w.state.value
        assertTrue(s.searched)
        assertNull(s.port)
        assertEquals(Esp32Step.Connect, s.step)
        assertEquals(BoardLook.Unplugged, s.look)
        assertEquals(listOf("ports"), board.commands())
        // plugged in: found on the next look
        board.plugged = true
        w.lookAtPorts()
        advanceUntilIdle()
        assertEquals(board.port, w.state.value.port)
    }

    @Test
    fun aPortAnotherProgramHolds() = runTest {
        val board = SimulatedBoard(portBusy = true)
        val w = wizard(board, HostOs.Windows)
        w.lookAtPorts()
        advanceUntilIdle()
        val p = assertNotNull(w.state.value.problem)
        assertEquals("port_busy", p.code)
        assertContains(p.hint, "serial monitor")
        assertEquals(BoardLook.Problem, w.state.value.look)
        board.portBusy = false
        w.retry()
        advanceUntilIdle()
        assertNull(w.state.value.problem)
        assertEquals(Esp32Step.Model, w.state.value.step)
    }

    @Test
    fun anUnsupportedChipSaysWhichOneItFound() = runTest {
        val board = SimulatedBoard(chip = "esp32s3", system = null)
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        val p = assertNotNull(w.state.value.problem)
        assertEquals("unsupported_chip", p.code)
        assertContains(p.hint, "an ESP32-S3")
        assertEquals(Esp32Step.Connect, w.state.value.step)
        w.installSystem()
        advanceUntilIdle()
        assertFalse("flash" in board.commands())
    }

    @Test
    fun pulledOutWhileFlashing() = runTest {
        val board = SimulatedBoard(system = null, pauseFlashAt = 0.3f)
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        w.installSystem()
        advanceUntilIdle()
        val flashing = assertIs<Esp32Task.Flashing>(w.state.value.task)
        assertEquals("write", flashing.phase)
        assertTrue((flashing.fraction ?: 0f) in 0.3f..0.5f)

        board.unplug()
        advanceUntilIdle()
        // one look without it is not enough (a board that resets drops off for a moment)
        w.lookAtPorts()
        advanceUntilIdle()
        assertEquals(board.port, w.state.value.port)
        w.lookAtPorts()
        advanceUntilIdle()
        val s = w.state.value
        assertNull(s.port)
        assertNull(s.task)
        assertEquals("unplugged", s.problem?.code)
        assertEquals(BoardLook.Unplugged, s.look)

        // back: looked at again, and the half-written system is no system
        board.plugged = true
        board.pauseFlashAt = null
        board.system = null
        w.lookAtPorts()
        advanceUntilIdle()
        assertNull(w.state.value.problem)
        assertEquals(Esp32Step.System, w.state.value.step)
    }

    @Test
    fun cancellingAnInstallIsNotAFailure() = runTest {
        val board = SimulatedBoard(pauseInstallAt = 0.5f)
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        w.installModel()
        advanceUntilIdle()
        val installing = assertIs<Esp32Task.Installing>(w.state.value.task)
        assertEquals(47, installing.tensorsTotal)
        assertTrue((installing.fraction ?: 0f) >= 0.5f)
        w.cancel()
        advanceUntilIdle()
        // asked with a `stop` line: the tool ends between two pieces, the board on its old model
        assertEquals(1, board.stopLines)
        assertNull(w.state.value.task)
        assertNull(w.state.value.problem)
        assertEquals(Esp32Step.Model, w.state.value.step)
        assertEquals("models", board.commands().last())
    }

    @Test
    fun aStoryStreamsAndStops() = runTest {
        val board = SimulatedBoard(store = mutableSetOf("stories260K"), running = "stories260K", pauseStoryAfter = 6)
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        w.ask("Once upon a time")
        advanceUntilIdle()
        val writing = w.state.value
        assertEquals(Esp32Task.Writing, writing.task)
        // what follows the prompt, as the board sends it
        assertEquals(", there was a little girl ", writing.story?.text)
        assertTrue(writing.story?.running == true)
        // the story is stopped with a line on stdin, not a signal
        w.cancel()
        advanceUntilIdle()
        val s = w.state.value
        assertNull(s.task)
        assertNull(s.problem)
        assertFalse(s.story!!.running)
        assertEquals(true, s.story.stats?.stopped)
        assertEquals(29.6, s.story.stats?.tokensPerSecond)
        assertEquals(listOf("ask", "--json", "--port", board.port, "--", "Once upon a time"), board.calls.last().first)

        // a story to its end
        board.pauseStoryAfter = null
        w.ask("Once upon a time")
        advanceUntilIdle()
        val whole = w.state.value.story!!
        assertFalse(whole.running)
        assertEquals(false, whole.stats?.stopped)
        assertTrue(whole.text.endsWith("big red ball."))
    }

    @Test
    fun aStopAskedBeforeTheToolHasStartedIsNotLost() = runTest {
        val board = SimulatedBoard(store = mutableSetOf("stories260K"), running = "stories260K")
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        // stop pressed before the tool's process is there: the line goes as it starts
        w.ask("Once upon a time")
        w.stopStory()
        advanceUntilIdle()
        assertEquals(1, board.stopLines)
        val story = w.state.value.story!!
        assertEquals(true, story.stats?.stopped)
        assertFalse(story.text.endsWith("big red ball."))

        // the same for Cancel just after "Install": the tool is stopped as it starts
        val fresh = SimulatedBoard(system = null, stepMs = 50)
        val w2 = wizard(fresh)
        w2.lookAtPorts()
        advanceUntilIdle()
        w2.installSystem()
        w2.cancel()
        advanceUntilIdle()
        assertNull(w2.state.value.task)
        assertNull(w2.state.value.problem)
        assertNull(fresh.system)
        assertEquals(Esp32Step.System, w2.state.value.step)
        // the flash stopped at its start, then the board was looked at again
        assertEquals(listOf("flash", "probe"), fresh.commands().takeLast(2))
    }

    @Test
    fun wifiPasswordsGoToStdinOnly() = runTest {
        val board = SimulatedBoard(store = mutableSetOf("quijote-260k"), running = "quijote-260k")
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        assertEquals("cavchat-8421", w.state.value.status?.wifi?.apPassword)

        w.openWifi()
        advanceUntilIdle()
        assertEquals(listOf("Casa", "Casa invitados", "Cafe libre"), w.state.value.wifi?.networks?.map { it.ssid })

        w.joinWifi("Casa", "wrong password")
        advanceUntilIdle()
        val failed = w.state.value.wifi!!
        assertNull(failed.joining)
        assertContains(failed.error!!, "Check its name and password")
        assertNull(w.state.value.problem)
        // the board forgot it and is back on its own network
        assertEquals(WifiMode.Own, w.state.value.status?.wifi?.mode)
        assertEquals(true, w.state.value.status?.wifi?.apOn)

        w.joinWifi("Casa", "secret")
        advanceUntilIdle()
        assertNull(w.state.value.wifi)
        val on = w.state.value.status?.wifi!!
        assertEquals("Casa", on.ssid)
        assertEquals("192.168.1.37", on.ip)
        assertEquals(WifiMode.Network, on.mode)
        assertTrue(on.onNetwork)

        val joins = board.calls.filter { "--ssid" in it.first }
        assertEquals(listOf("wrong password", "secret"), joins.map { it.second })
        board.calls.forEach { (args, _) -> assertFalse(args.any { "secret" in it || "wrong password" in it }, "a password in $args") }

        // its own network on beside it: `sta+ap`, still on Casa
        w.accessPoint(true)
        advanceUntilIdle()
        assertEquals(WifiMode.NetworkAndOwn, w.state.value.status?.wifi?.mode)
        assertTrue(w.state.value.status?.wifi?.onNetwork == true)

        // Casa out of range: the board keeps trying it, its own network up meanwhile
        board.networkInRange = false
        w.probe()
        advanceUntilIdle()
        val away = w.state.value.status?.wifi!!
        assertTrue(away.trying)
        assertFalse(away.onNetwork)
        assertNull(away.ip)
        assertEquals(true, away.apOn)
        board.networkInRange = true

        // back on Casa; out of range again, unread: the sheet reads the board as it opens
        w.probe()
        advanceUntilIdle()
        assertTrue(w.state.value.status?.wifi?.onNetwork == true)
        board.networkInRange = false
        val before = board.commands().size
        w.openWifi()
        advanceUntilIdle()
        assertEquals(listOf("status", "wifi"), board.commands().drop(before))
        assertTrue(w.state.value.status?.wifi?.trying == true, "${w.state.value.status?.wifi}")
        w.closeWifi()
        board.networkInRange = true

        w.forgetWifi()
        advanceUntilIdle()
        assertNull(w.state.value.status?.wifi?.ssid)
        assertFalse(w.state.value.status?.wifi?.onNetwork == true)
        w.accessPoint(false)
        advanceUntilIdle()
        assertEquals(false, w.state.value.status?.wifi?.apOn)
    }

    @Test
    fun looksAreGatheredWhileTheSheetIsOpen() = runTest {
        // the second look misses Casa, as real scans miss networks now and then
        val board = SimulatedBoard(store = mutableSetOf("quijote-260k"), running = "quijote-260k", missedOnScan = { if (it == 2) setOf("Casa") else emptySet() })
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        w.openWifi()
        advanceUntilIdle()
        // a hidden network (no name) is left out, and Casa on two access points shows once, at its strongest
        val first = w.state.value.wifi!!
        assertEquals(listOf("Casa", "Casa invitados", "Cafe libre"), first.networks?.map { it.ssid })
        assertEquals(-48, first.networks?.first()?.rssi)
        assertEquals(emptySet(), first.missed)

        w.scanWifi()
        advanceUntilIdle()
        val second = w.state.value.wifi!!
        assertEquals(listOf("Casa invitados", "Cafe libre", "Casa"), second.networks?.map { it.ssid })
        assertEquals(setOf("Casa"), second.missed)

        w.scanWifi()
        advanceUntilIdle()
        assertEquals(emptySet(), w.state.value.wifi?.missed)
        assertEquals(listOf("Casa", "Casa invitados", "Cafe libre"), w.state.value.wifi?.networks?.map { it.ssid })

        // a new sheet starts afresh; a network typed by hand is joined as any other
        w.closeWifi()
        w.openWifi()
        advanceUntilIdle()
        assertEquals(3, w.state.value.wifi?.networks?.size)
        w.joinWifi("Oculta", "secret")
        advanceUntilIdle()
        assertNull(w.state.value.wifi)
        assertEquals("Oculta", w.state.value.status?.wifi?.ssid)
        assertEquals("secret", board.calls.last().second)
    }

    @Test
    fun erasingTheModelsGoesBackToAddAModel() = runTest {
        val board = SimulatedBoard(store = mutableSetOf("quijote-260k"), running = "quijote-260k")
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        assertEquals(Esp32Step.Try, w.state.value.step)
        w.eraseModels()
        advanceUntilIdle()
        assertEquals(Esp32Step.Model, w.state.value.step)
        assertTrue(w.state.value.store.isEmpty())
        w.restart()
        advanceUntilIdle()
        assertEquals("reboot", board.commands().last())
        assertNull(w.state.value.problem)
    }

    @Test
    fun oneCommandAtATime() = runTest {
        val board = SimulatedBoard(pauseInstallAt = 0.2f)
        val w = wizard(board)
        w.lookAtPorts()
        advanceUntilIdle()
        w.installModel()
        advanceUntilIdle()
        val before = board.calls.size
        // asked for while an install runs: nothing else starts
        w.restart()
        w.ask("hello")
        w.openWifi()
        w.probe()
        advanceUntilIdle()
        assertEquals(before, board.calls.size)
        w.cancel()
        advanceUntilIdle()
    }

    @Test
    fun aToolThatWillNotStart() = runTest {
        val w = Esp32Wizard(
            Esp32Bundle(Esp32Runner { _, _ -> throw IllegalStateException("not executable") }, "/f", "/h", "0.2.0", HostOs.Linux),
            work(),
        )
        w.lookAtPorts()
        advanceUntilIdle()
        assertEquals("tool", w.state.value.problem?.code)
        assertEquals("not executable", w.state.value.problem?.details)
    }

    @Test
    fun aCommandThatEndsWithoutAnEventStillFails() = runTest {
        val board = SimulatedBoard()
        val crashing = Esp32Runner { args, input ->
            if (args.first() != "models") return@Esp32Runner board.start(args, input)
            object : Esp32Run {
                override val stdout = kotlinx.coroutines.flow.flowOf("garbage")
                override fun send(line: String) = Unit
                override fun cancel() = Unit
                override suspend fun exitCode() = 101
                override fun details() = "thread 'main' panicked"
            }
        }
        val w = Esp32Wizard(Esp32Bundle(crashing, "/f", "/h", "0.2.0", HostOs.Mac), work())
        w.lookAtPorts()
        advanceUntilIdle()
        val p = assertNotNull(w.state.value.problem)
        assertEquals("tool", p.code)
        assertContains(p.details!!, "panicked")
    }

    @Test
    fun portsAreLookedAtOnlyWhileShown() = runTest {
        val board = SimulatedBoard(plugged = false)
        val w = Esp32Wizard(Esp32Bundle(board, "/f", "/h", "0.2.0", HostOs.Mac), work(), pollMs = 1_500)
        w.show()
        runCurrent()
        advanceTimeBy(4_000)
        val shown = board.calls.size
        assertEquals(3, shown)
        w.hide()
        advanceTimeBy(10_000)
        assertEquals(shown, board.calls.size)
    }
}
