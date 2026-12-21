package com.bitlakelab.cavchat.tools.esp32

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The four steps, in order. */
enum class Esp32Step { Connect, System, Model, Try }

/** How the drawn board looks: unplugged (faded), connected (blue), working (pulsing), ready (green), a problem (red). */
enum class BoardLook { Unplugged, Connected, Working, Ready, Problem }

/** Our system on the board against the one this app carries. */
enum class SystemState { Unknown, None, Older, Current, Newer }

/** Something that went wrong, in plain words: what, and what to do. */
data class Esp32Problem(val code: String, val title: String, val hint: String, val details: String? = null)

/** The command running on the board now. */
sealed interface Esp32Task {
    data class Probing(val port: String) : Esp32Task
    data class Flashing(val update: Boolean, val eraseAll: Boolean, val phase: String = "connect", val done: Long = 0, val total: Long = 0) : Esp32Task {
        /** The write's share done, once it started. */
        val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
    }
    data object LoadingModels : Esp32Task
    data class Installing(
        val model: CatalogModel,
        val phase: String = "plan",
        val done: Long = 0,
        val total: Long = 0,
        val tensorsDone: Int? = null,
        val tensorsTotal: Int? = null,
    ) : Esp32Task {
        val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
    }
    data object Writing : Esp32Task
    data class Wifi(val label: String) : Esp32Task
    data class Other(val label: String) : Esp32Task
}

/** A story the board is writing, or wrote. */
data class Story(val prompt: String, val text: String = "", val running: Boolean = true, val stats: AskStats? = null)

/**
 * The Wi-Fi sheet: networks in range, one being joined, what went wrong. A scan misses networks
 * now and then, so [networks] gathers every look since the sheet opened: [missed] are the ones
 * the last look did not see.
 */
data class WifiSheet(
    val scanning: Boolean = false,
    val networks: List<WifiNetwork>? = null,
    val missed: Set<String> = emptySet(),
    val joining: String? = null,
    val error: String? = null,
) {
    companion object {
        /**
         * [seen] (the last look) strongest first, a network on several access points once and
         * nameless (hidden) ones left out, then those of [before] it missed, in their order.
         */
        fun merge(before: List<WifiNetwork>?, seen: List<WifiNetwork>): Pair<List<WifiNetwork>, Set<String>> {
            val fresh = seen.filter { it.ssid.isNotBlank() }
                .groupBy { it.ssid }.values.map { same -> same.maxBy { it.rssi ?: -200 } }
                .sortedByDescending { it.rssi ?: -200 }
            val kept = before.orEmpty().filter { b -> fresh.none { it.ssid == b.ssid } }
            return (fresh + kept) to kept.mapTo(mutableSetOf()) { it.ssid }
        }
    }
}

data class Esp32State(
    /** The firmware version this app installs. */
    val firmware: String,
    val host: HostOs,
    val ports: List<SerialPort> = emptyList(),
    /** At least one look at the ports is done. */
    val searched: Boolean = false,
    /** The board's port. */
    val port: String? = null,
    val board: BoardInfo? = null,
    val status: BoardStatus? = null,
    val task: Esp32Task? = null,
    val problem: Esp32Problem? = null,
    val catalog: List<CatalogModel>? = null,
    val store: List<StoredModel> = emptyList(),
    /** The manifest of the model the board runs, as `models` says it. */
    val running: String? = null,
    val selected: String? = null,
    /** The user asked to pick another model while one runs. */
    val changingModel: Boolean = false,
    val story: Story? = null,
    val wifi: WifiSheet? = null,
) {
    val system: SystemInfo? get() = board?.system

    val systemState: SystemState
        get() {
            val b = board ?: return SystemState.Unknown
            val s = b.system ?: return SystemState.None
            val d = compareVersions(s.firmware, firmware)
            return when {
                d < 0 -> SystemState.Older
                d > 0 -> SystemState.Newer
                else -> SystemState.Current
            }
        }

    /** The catalog id of the running model: from the board's status (the latest word), else from `models`. */
    val runningId: String?
        get() {
            val s = status ?: return store.firstOrNull { it.running || (running != null && it.manifest == running) }?.id
            val m = s.model ?: return null
            return store.firstOrNull { it.manifest == m.id }?.id ?: m.name?.takeIf { n -> catalog?.any { it.id == n } == true }
                ?: store.firstOrNull { it.running }?.id
        }

    val runningModel: CatalogModel? get() = runningId?.let { id -> catalog?.firstOrNull { it.id == id } }

    val step: Esp32Step
        get() = when {
            board == null || !board.supported -> Esp32Step.Connect
            systemState == SystemState.None || systemState == SystemState.Older -> Esp32Step.System
            status?.model == null || changingModel -> Esp32Step.Model
            else -> Esp32Step.Try
        }

    val look: BoardLook
        get() = when {
            port == null -> BoardLook.Unplugged
            task != null -> BoardLook.Working
            problem != null -> BoardLook.Problem
            board != null && step == Esp32Step.Try -> BoardLook.Ready
            else -> BoardLook.Connected
        }

    val busy: Boolean get() = task != null
}

/**
 * Tools › ESP32: a board found on USB, the system installed or updated, a model added and tried,
 * through `cav-esp32 --json`. One command at a time on the port; only `ports` runs beside them
 * (it opens nothing), every [pollMs] while the screen is shown. It lives as long as the app: an
 * install goes on while the user is elsewhere.
 */
class Esp32Wizard(
    private val bundle: Esp32Bundle,
    private val scope: CoroutineScope,
    private val pollMs: Long = 1_500,
    /** Looks a port must be missing from before the board counts as unplugged. */
    private val goneAfter: Int = 2,
    private val stopGraceMs: Long = 20_000,
) {
    private val _state = MutableStateFlow(Esp32State(bundle.firmwareVersion, bundle.host))
    val state: StateFlow<Esp32State> = _state.asStateFlow()

    private val portLock = Mutex()
    private var watcher: Job? = null
    private var viewers = 0
    private var missing = 0
    private var generation = 0
    private var taskJob: Job? = null

    @kotlin.concurrent.Volatile
    private var current: Esp32Run? = null

    /** The user stopped the command that runs: its end is not a failure. */
    @kotlin.concurrent.Volatile
    private var stopping = false

    /** A stop asked for before the command's process started: [run] passes it on as it starts. */
    @kotlin.concurrent.Volatile
    private var stopAsked = false

    /** The screen is shown: look at the ports now and every [pollMs]. */
    fun show() {
        viewers++
        if (watcher?.isActive == true) return
        watcher = scope.launch {
            while (isActive) {
                lookAtPorts()
                delay(pollMs)
            }
        }
    }

    /** The screen is gone: stop looking (a command that runs goes on). */
    fun hide() {
        viewers = (viewers - 1).coerceAtLeast(0)
        if (viewers == 0) {
            watcher?.cancel()
            watcher = null
        }
    }

    /** `ports --json` once: notices a board plugged in or pulled out. */
    suspend fun lookAtPorts() {
        val run = try {
            bundle.runner.start(Esp32Commands.ports(), null)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            _state.update { it.copy(searched = true, problem = toolMissing(e)) }
            return
        }
        var ports: List<SerialPort>? = null
        try {
            run.stdout.collect { line ->
                when (val e = Esp32Json.parse(line)) {
                    is Esp32Event.Ports -> ports = e.ports
                    // no port at all, as an error: the same as an empty list
                    is Esp32Event.Error -> if (e.code == "no_board") ports = emptyList()
                    else -> Unit
                }
            }
            run.exitCode()
        } catch (e: CancellationException) {
            run.cancel()
            throw e
        }
        val found = ports
        if (found != null) onPorts(found) else _state.update { it.copy(searched = true) }
    }

    private fun onPorts(list: List<SerialPort>) {
        _state.update { it.copy(ports = list, searched = true) }
        val chosen = _state.value.port
        if (chosen != null) {
            if (list.none { it.port == chosen }) {
                if (++missing >= goneAfter) unplugged()
            } else {
                missing = 0
            }
            return
        }
        val candidate = list.firstOrNull { it.likely } ?: return
        if (_state.value.problem?.code == "unplugged") _state.update { it.copy(problem = null) }
        choosePort(candidate.port)
    }

    private fun unplugged() {
        val s = _state.value
        // a command that was running, or one that just failed as the cable went
        val wasWorking = (s.task != null && s.task !is Esp32Task.Probing) || s.problem?.code in CUT
        missing = 0
        generation++
        current?.cancel()
        taskJob?.cancel()
        _state.update {
            it.copy(
                port = null, board = null, status = null, catalog = null, store = emptyList(), running = null,
                task = null, changingModel = false, wifi = null, story = it.story?.copy(running = false),
                problem = if (wasWorking) {
                    Esp32Problem("unplugged", "The board was unplugged", "Plug it back in to go on. Whatever it was doing stopped: do it again once it's back.")
                } else null,
            )
        }
    }

    /** Uses the board on [port] (the first likely one is taken by itself; the menu offers the others). */
    fun choosePort(port: String) {
        if (_state.value.busy) return
        missing = 0
        _state.update { it.copy(port = port, board = null, status = null, catalog = null, store = emptyList(), running = null, problem = null, changingModel = false) }
        probe()
    }

    /** Looks at the board again: `probe`, then its models when our system runs. */
    fun probe() {
        val port = _state.value.port ?: return
        launchTask(Esp32Task.Probing(port)) { p -> probeNow(p) }
    }

    private suspend fun probeNow(port: String) {
        setTask(Esp32Task.Probing(port))
        val o = run(Esp32Commands.probe(port)) { e ->
            if (e is Esp32Event.Board) {
                _state.update { it.copy(board = e.board, status = e.board.status, problem = if (e.board.supported) null else unsupported(e.board)) }
            }
        }
        if (o.failed) {
            fail(o)
            return
        }
        val s = _state.value
        if (s.board?.supported == true && (s.systemState == SystemState.Current || s.systemState == SystemState.Newer)) refreshModels(port)
    }

    /** Installs the system (a board running something else: the whole flash is erased first) or updates it. */
    fun installSystem() {
        val s = _state.value
        val board = s.board ?: return
        if (!board.supported) return
        val eraseAll = board.system == null
        val task = Esp32Task.Flashing(update = s.systemState == SystemState.Older, eraseAll = eraseAll)
        launchTask(task) { port ->
            val o = run(Esp32Commands.flash(port, bundle.firmwareDir, eraseAll)) { e ->
                when (e) {
                    is Esp32Event.Phase -> updateTask<Esp32Task.Flashing> { it.copy(phase = e.phase) }
                    is Esp32Event.Progress -> updateTask<Esp32Task.Flashing> { it.copy(phase = e.phase, done = e.done, total = e.total) }
                    is Esp32Event.Done -> _state.update {
                        it.copy(
                            board = it.board?.copy(system = e.system ?: SystemInfo("CavChat", bundle.firmwareVersion)),
                            status = e.status ?: it.status,
                            catalog = if (eraseAll) null else it.catalog,
                        )
                    }
                    else -> Unit
                }
            }
            when {
                o.cancelled -> probeNow(port)
                o.failed -> fail(o)
                else -> refreshModels(port)
            }
        }
    }

    private suspend fun refreshModels(port: String) {
        setTask(Esp32Task.LoadingModels)
        val o = run(Esp32Commands.models(port, bundle.hubDir)) { e ->
            if (e is Esp32Event.Models) {
                _state.update { s ->
                    val next = s.copy(catalog = e.catalog, store = e.store, running = e.running)
                    next.copy(selected = s.selected?.takeIf { id -> e.catalog.any { it.id == id } } ?: defaultPick(next))
                }
            }
        }
        if (o.failed) fail(o)
    }

    /** The model to offer: the one running, else the first that fits and is not on the board, else the first that fits. */
    private fun defaultPick(s: Esp32State): String? {
        val c = s.catalog ?: return null
        return s.runningId ?: c.firstOrNull { it.fits && !it.installed }?.id ?: c.firstOrNull { it.fits }?.id ?: c.firstOrNull()?.id
    }

    fun select(id: String) = _state.update { it.copy(selected = id) }

    /** Back to the catalog to pick another model while one runs. */
    fun changeModel(change: Boolean = true) = _state.update { it.copy(changingModel = change) }

    /**
     * The selected model on the board: switched to when the store holds it whole, else installed
     * (only what the store lacks is sent; an empty store is erased first, as on a fresh board).
     */
    fun installModel() {
        val s = _state.value
        val m = s.catalog?.firstOrNull { it.id == s.selected } ?: return
        if (m.installed && !m.update) {
            if (s.runningId == m.id) {
                _state.update { it.copy(changingModel = false) }
                return
            }
            simple("Switching to ${m.name}") { port ->
                run(Esp32Commands.use(port, m.id)) { e ->
                    if (e is Esp32Event.Done) _state.update { it.copy(status = e.status ?: it.status, changingModel = false, story = null) }
                }
            }
            return
        }
        val erase = s.store.isEmpty()
        launchTask(Esp32Task.Installing(m)) { port ->
            val o = run(Esp32Commands.install(port, m.id, bundle.hubDir, erase)) { e ->
                when (e) {
                    is Esp32Event.Phase -> updateTask<Esp32Task.Installing> { it.copy(phase = e.phase) }
                    is Esp32Event.Progress -> updateTask<Esp32Task.Installing> {
                        it.copy(phase = e.phase, done = e.done, total = e.total, tensorsDone = e.tensorsDone ?: it.tensorsDone, tensorsTotal = e.tensorsTotal ?: it.tensorsTotal)
                    }
                    is Esp32Event.Done -> _state.update { it.copy(status = e.status ?: it.status, changingModel = false, story = null) }
                    else -> Unit
                }
            }
            when {
                o.cancelled -> refreshModels(port)
                o.failed -> fail(o)
                else -> refreshModels(port)
            }
        }
    }

    /** The board writes a story that starts with [prompt]. */
    fun ask(prompt: String) {
        if (prompt.isBlank()) return
        launchTask(Esp32Task.Writing) { port ->
            _state.update { it.copy(story = Story(prompt)) }
            val o = run(Esp32Commands.ask(port, prompt)) { e ->
                when (e) {
                    is Esp32Event.Token -> _state.update { s -> s.copy(story = s.story?.copy(text = s.story.text + e.text)) }
                    is Esp32Event.Done -> _state.update { s -> s.copy(story = s.story?.copy(running = false, stats = e.ask)) }
                    else -> Unit
                }
            }
            _state.update { s -> s.copy(story = s.story?.copy(running = false)) }
            if (o.failed && !o.cancelled) fail(o)
        }
    }

    /** Stops the story: a `stop` line, which the board answers with the end of the story. */
    fun stopStory() {
        if (_state.value.task != Esp32Task.Writing) return
        val run = current
        if (run != null) stop(run, Esp32Task.Writing) else stopAsked = true
    }

    /**
     * Stops what runs. A story and an install are asked to stop with a `stop` line (an install
     * stops between two pieces, the board back on its old model); an install that has not ended
     * [stopGraceMs] later is stopped as any other command is.
     */
    fun cancel() {
        val task = _state.value.task
        if (task == Esp32Task.Writing) {
            stopStory()
            return
        }
        if (task == null) return
        stopping = true
        val run = current
        if (run != null) stop(run, task) else stopAsked = true
    }

    private fun stop(run: Esp32Run, task: Esp32Task?) {
        when (task) {
            Esp32Task.Writing -> run.send("stop")
            is Esp32Task.Installing -> {
                run.send("stop")
                scope.launch {
                    delay(stopGraceMs)
                    if (current === run) run.cancel()
                }
            }
            else -> run.cancel()
        }
    }

    /**
     * Opens the Wi-Fi sheet: reads the board's Wi-Fi again first (it may have left its network
     * since the board was last read; the app does not poll it), then looks for networks.
     */
    fun openWifi() {
        _state.update { it.copy(wifi = WifiSheet()) }
        launchTask(Esp32Task.Wifi("Looking for networks")) { port ->
            refreshStatus(port)
            scanNow(port)
        }
    }

    fun closeWifi() {
        if (_state.value.task is Esp32Task.Wifi) cancel()
        _state.update { it.copy(wifi = null) }
    }

    fun scanWifi() = launchTask(Esp32Task.Wifi("Looking for networks")) { port -> scanNow(port) }

    private suspend fun scanNow(port: String) {
        _state.update { it.copy(wifi = (it.wifi ?: WifiSheet()).copy(scanning = true, error = null)) }
        val o = run(Esp32Commands.wifiScan(port)) { e ->
            if (e is Esp32Event.Networks) {
                _state.update { s ->
                    s.copy(wifi = s.wifi?.let { sheet -> WifiSheet.merge(sheet.networks, e.networks).let { (all, missed) -> sheet.copy(networks = all, missed = missed) } })
                }
            }
        }
        _state.update { s -> s.copy(wifi = s.wifi?.copy(scanning = false, error = if (o.failed && !o.cancelled) explain(o).let { "${it.title}. ${it.hint}" } else null)) }
    }

    /** Joins [ssid]: the password goes to the tool's stdin, never in its arguments. The board restarts into it. */
    fun joinWifi(ssid: String, password: String) {
        launchTask(Esp32Task.Wifi("Joining $ssid")) { port ->
            _state.update { it.copy(wifi = (it.wifi ?: WifiSheet()).copy(joining = ssid, error = null)) }
            val o = run(Esp32Commands.wifiJoin(port, ssid), input = password) { e ->
                if (e is Esp32Event.Done && e.wifi != null) _state.update { s -> s.copy(status = s.status?.copy(wifi = e.wifi)) }
            }
            when {
                o.cancelled -> _state.update { s -> s.copy(wifi = s.wifi?.copy(joining = null)) }
                o.failed -> {
                    val msg = if (o.error?.code == "wifi_failed") "Couldn't join $ssid. Check its name and password, and that it's a 2.4 GHz network: the board is back on its own network."
                    else explain(o).let { "${it.title}. ${it.hint}" }
                    _state.update { s -> s.copy(wifi = s.wifi?.copy(joining = null, error = msg)) }
                    refreshStatus(port)
                }
                else -> _state.update { it.copy(wifi = null) }
            }
        }
    }

    /** Forgets the saved network: the board goes back to its own access point. */
    fun forgetWifi() = wifiChange("Forgetting the network") { Esp32Commands.wifiOff(it) }

    /** The board's own access point on or off. */
    fun accessPoint(on: Boolean) = wifiChange(if (on) "Turning its network on" else "Turning its network off") { Esp32Commands.accessPoint(it, on) }

    private fun wifiChange(label: String, args: (String) -> List<String>) {
        launchTask(Esp32Task.Wifi(label)) { port ->
            val o = run(args(port)) { e ->
                if (e is Esp32Event.Done) _state.update { s -> s.copy(status = e.status ?: s.status?.copy(wifi = e.wifi ?: s.status.wifi)) }
            }
            if (o.failed && !o.cancelled) _state.update { s -> s.copy(wifi = s.wifi?.copy(error = explain(o).let { "${it.title}. ${it.hint}" })) }
        }
    }

    private suspend fun refreshStatus(port: String) {
        run(Esp32Commands.status(port)) { e -> if (e is Esp32Event.Status) _state.update { it.copy(status = e.status) } }
    }

    fun restart() = simple("Restarting") { port ->
        run(Esp32Commands.reboot(port)) { e -> if (e is Esp32Event.Done) _state.update { it.copy(status = e.status ?: it.status) } }
    }

    /** Empties the board's model store (the running model with it). */
    fun eraseModels() = simple("Erasing the models") { port ->
        val o = run(Esp32Commands.erase(port)) { e -> if (e is Esp32Event.Done) _state.update { it.copy(status = e.status, story = null) } }
        if (!o.failed) refreshModels(port)
        o
    }

    fun dismissProblem() = _state.update { it.copy(problem = null) }

    /** After a problem: look at the board again. */
    fun retry() {
        _state.update { it.copy(problem = null) }
        if (_state.value.port != null) probe()
    }

    // ---------------------------------------------------------------------------------------

    private fun simple(label: String, block: suspend (String) -> Outcome) {
        launchTask(Esp32Task.Other(label)) { port ->
            val o = block(port)
            if (o.failed && !o.cancelled) fail(o)
        }
    }

    private fun launchTask(task: Esp32Task, block: suspend (port: String) -> Unit) {
        val s = _state.value
        val port = s.port ?: return
        if (s.busy) return
        val gen = ++generation
        stopAsked = false
        _state.update { it.copy(task = task, problem = null) }
        taskJob = scope.launch {
            try {
                block(port)
            } finally {
                if (generation == gen) _state.update { it.copy(task = null) }
            }
        }
    }

    private fun setTask(task: Esp32Task) = _state.update { it.copy(task = task) }

    private inline fun <reified T : Esp32Task> updateTask(crossinline f: (T) -> T) =
        _state.update { s -> (s.task as? T)?.let { s.copy(task = f(it)) } ?: s }

    private class Outcome(val error: Esp32Event.Error?, val code: Int, val details: String, stopped: Boolean = false) {
        val cancelled: Boolean = stopped || error?.code == "cancelled"
        val failed: Boolean get() = error != null || code != 0
    }

    private suspend fun run(args: List<String>, input: String? = null, onEvent: (Esp32Event) -> Unit): Outcome = portLock.withLock {
        val r = try {
            bundle.runner.start(args, input)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return@withLock Outcome(Esp32Event.Error("tool", e.message ?: e.toString()), -1, e.toString())
        }
        stopping = false
        current = r
        if (stopAsked) {
            stopAsked = false
            stopping = true
            stop(r, _state.value.task)
        }
        try {
            var error: Esp32Event.Error? = null
            r.stdout.collect { line ->
                val e = Esp32Json.parse(line) ?: return@collect
                if (e is Esp32Event.Error) error = e
                onEvent(e)
            }
            Outcome(error, r.exitCode(), r.details(), stopped = stopping)
        } catch (e: CancellationException) {
            r.cancel()
            throw e
        } finally {
            current = null
        }
    }

    private fun fail(o: Outcome) {
        if (o.cancelled) return
        _state.update { it.copy(problem = explain(o)) }
    }

    private fun toolMissing(e: Exception) = Esp32Problem(
        "tool", "The ESP32 tool couldn't start", "This copy of CavChat may be damaged: install it again.", e.message,
    )

    private fun unsupported(b: BoardInfo) = Esp32Problem(
        "unsupported_chip", "This board isn't supported yet",
        "It has ${chipName(b.chip)}${b.flashSize?.let { " with ${it / (1024 * 1024)} MB of flash" } ?: ""}. " +
            "CavChat's system runs on the classic ESP32 with at least 4 MB of flash.",
        b.reason,
    )

    /** An error event (or a tool that stopped without one) in plain words, with what to do. */
    private fun explain(o: Outcome): Esp32Problem {
        val e = o.error
        val details = listOfNotNull(e?.message?.takeIf { it.isNotBlank() }, o.details.takeIf { it.isNotBlank() }).joinToString("\n\n").ifEmpty { null }
        val host = bundle.host
        return when (e?.code) {
            null -> Esp32Problem("tool", "The ESP32 tool stopped", "Try again. If it keeps happening, unplug the board and plug it back in.", details ?: "exit code ${o.code}")
            "no_board" -> Esp32Problem(
                e.code, "No board found",
                "Plug your ESP32 in with a USB data cable (some cables only charge)." +
                    if (host == HostOs.Windows) " If it still doesn't show up, install the USB driver for its chip: CP210x (Silicon Labs) or CH340 (WCH)." else "",
                details,
            )
            "many_boards" -> Esp32Problem(e.code, "More than one board", "Pick the board's port from the list.", details)
            "port_busy" -> Esp32Problem(e.code, "Another program is using the board", "Close the Arduino IDE, any serial monitor or other tool using it, then try again.", details)
            "permission" -> Esp32Problem(
                e.code, "CavChat may not open the board's port",
                when (host) {
                    HostOs.Linux -> "Add yourself to the dialout group (uucp on Arch): sudo usermod -aG dialout \$USER, then log out and back in."
                    HostOs.Windows -> "Close other programs using the port and try again; if it keeps failing, reinstall the board's USB driver."
                    HostOs.Mac -> "Unplug the board and plug it back in, then try again."
                },
                details,
            )
            "no_answer" -> Esp32Problem(e.code, "The board didn't answer", "Hold the BOOT button while you plug it in, or try another USB cable.", details)
            "unsupported_chip" -> Esp32Problem(
                e.code, "This board isn't supported yet",
                (_state.value.board?.chip?.let { "It has ${chipName(it)}. " } ?: "") + "CavChat's system runs on the classic ESP32 with at least 4 MB of flash.",
                details,
            )
            "no_system" -> Esp32Problem(e.code, "The system isn't on the board", "Install the system first.", details)
            "busy" -> Esp32Problem(e.code, "The board is busy", "It's installing or writing something. Wait a moment, then try again.", details)
            "not_in_catalog" -> Esp32Problem(e.code, "That model isn't in this app's catalog", "Pick another model.", details)
            "does_not_fit" -> Esp32Problem(e.code, "That model doesn't fit on this board", "Pick a smaller model.", details)
            "refused" -> Esp32Problem(e.code, "The board refused the model", "Its signature or contents didn't check out. Try installing it again.", details)
            "flash_failed" -> Esp32Problem(e.code, "Installing the system failed", "Try again. If it keeps failing, hold BOOT while you plug the board in, or try another cable.", details)
            "install_failed" -> Esp32Problem(e.code, "Installing the model failed", "Try again: it goes on from what already arrived.", details)
            "timeout" -> Esp32Problem(e.code, "The board took too long to answer", "Try again. If it keeps happening, unplug it and plug it back in.", details)
            "wifi_failed" -> Esp32Problem(e.code, "Couldn't join the network", "Check its name and password, and that it's a 2.4 GHz network. The board is back on its own network.", details)
            "wifi_off" -> Esp32Problem(e.code, "The board's Wi-Fi is off", "Turn its own network on to look for networks.", details)
            "no_model" -> Esp32Problem(e.code, "No model runs on the board", "Add a model first.", details)
            "not_in_store" -> Esp32Problem(e.code, "That model isn't on the board", "Add it to the board first.", details)
            "board" -> Esp32Problem(e.code, "The board refused it", e.message.ifBlank { "Try again." }, details)
            "usage" -> Esp32Problem(e.code, "CavChat asked the tool for something it doesn't do", "This is a bug in CavChat: please report it.", details)
            else -> Esp32Problem(e.code, "Something went wrong", "Try again. If it keeps happening, unplug the board and plug it back in.", details)
        }
    }

    companion object {
        /** How a command ends when the cable goes mid-way. */
        private val CUT = setOf("io", "timeout", "flash_failed", "install_failed", "tool")

        /** `esp32s3` as people say it: "an ESP32-S3". */
        fun chipName(chip: String?): String {
            val c = chip?.lowercase()?.trim() ?: return "another chip"
            if (!c.startsWith("esp32")) return "a $chip"
            val rest = c.removePrefix("esp32").removePrefix("-").uppercase()
            return if (rest.isEmpty()) "an ESP32" else "an ESP32-$rest"
        }
    }
}
