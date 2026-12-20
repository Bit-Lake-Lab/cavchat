package com.bitlakelab.cavchat.tools.esp32

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/*
 * What `iag-esp32 --json` writes, one object per line (iagallery-esp32 docs/APP.md, contract 1).
 * A reader ignores the fields and events it does not know.
 */

data class UsbInfo(val vid: String?, val pid: String?, val manufacturer: String?, val product: String?, val serial: String?)

data class SerialPort(val port: String, val likely: Boolean, val usb: UsbInfo? = null) {
    /** What to call it in a list: the bridge's product name, else the port. */
    val label: String get() = usb?.product?.takeIf { it.isNotBlank() } ?: port
}

/** Our system on the board: its name and firmware version. */
data class SystemInfo(val name: String, val firmware: String)

data class RunningModel(val id: String?, val name: String?, val tensors: Int?, val bytes: Long?, val trainedContext: Int?)

/**
 * The board's Wi-Fi, from its `wifi.mode`: with a saved network it is `sta` (joined, or trying)
 * or `sta+ap` (its own network up beside it, after three failed tries); whether it is on that
 * network is [WifiInfo.onNetwork].
 */
enum class WifiMode {
    /** A saved network, joined or being tried (`sta`). */
    Network,

    /** A saved network and its own network up too (`sta+ap`). */
    NetworkAndOwn,

    /** Its own network alone (`ap`). */
    Own,

    /** Off (`off`). */
    Off,
    ;

    val hasNetwork: Boolean get() = this == Network || this == NetworkAndOwn

    companion object {
        /** The firmware writes `sta`, `sta+ap`, `ap` and `off`; `station` is an older word for `sta`. */
        fun parse(mode: String?): WifiMode? = when (mode?.trim()?.lowercase()) {
            "sta", "station" -> Network
            "sta+ap", "ap+sta", "apsta" -> NetworkAndOwn
            "ap" -> Own
            "off" -> Off
            else -> null
        }
    }
}

data class WifiInfo(
    /** Null for a mode this app does not know. */
    val mode: WifiMode?,
    val ssid: String?,
    val ip: String?,
    val rssi: Int?,
    val apOn: Boolean?,
    val apSsid: String?,
    /** The board's own access point's password, when the tool gives it (shown hidden). */
    val apPassword: String?,
    val hostname: String?,
    val error: String?,
) {
    /** On its saved network [ssid]: [ip] is the address it got there (only that network gives one). */
    val onNetwork: Boolean get() = mode?.hasNetwork == true && ssid != null && ip != null

    /** A saved network [ssid] it has not joined (yet): out of range, or a wrong password. */
    val trying: Boolean get() = mode?.hasNetwork == true && ssid != null && ip == null
}

/** The board's own `/status`, the fields the app shows. */
data class BoardStatus(
    val firmware: String?,
    val chip: String?,
    val model: RunningModel?,
    /** The context the running model was loaded with. */
    val context: Int?,
    val heapFree: Long?,
    val heapTotal: Long?,
    val storeFree: Long?,
    val storeTensors: Int?,
    val wifi: WifiInfo?,
    val busy: Boolean?,
)

data class BoardInfo(
    val port: String?,
    val chip: String?,
    val revision: String?,
    val flashSize: Long?,
    val psram: Boolean?,
    val mac: String?,
    val features: List<String>,
    val supported: Boolean,
    val reason: String?,
    /** Null when our system does not run (a blank board, another program). */
    val system: SystemInfo?,
    val status: BoardStatus?,
)

data class StoredModel(
    val id: String,
    /** Null for a model the catalog lacks. */
    val version: Int?,
    val manifest: String?,
    val bytes: Long?,
    val whole: Boolean,
    val name: String? = null,
    /** The board runs it. */
    val running: Boolean = false,
)

data class CatalogModel(
    val id: String,
    val name: String,
    val description: String?,
    val language: String?,
    val version: Int?,
    val bytes: Long?,
    val license: String?,
    val samplePrompt: String?,
    val fits: Boolean,
    /** The context this board would load it with. */
    val context: Int?,
    val installed: Boolean,
    val update: Boolean,
)

data class WifiNetwork(val ssid: String, val rssi: Int?, val secure: Boolean)

data class AskStats(
    val tokens: Int?,
    val firstMs: Long?,
    val ms: Long?,
    val tokensPerSecond: Double?,
    val context: Int?,
    val stopped: Boolean,
    val promptTokens: Int? = null,
    /** `stop` (the model ended it), `length` (the most tokens it may write), `cancel` (stopped). */
    val finish: String? = null,
    /** Times the board ran out of positions and went on from the second half (firmware 0.2.1). */
    val rolled: Int? = null,
)

sealed interface Esp32Event {
    data class Ports(val ports: List<SerialPort>) : Esp32Event
    data class Board(val board: BoardInfo) : Esp32Event
    data class Status(val status: BoardStatus) : Esp32Event
    data class Phase(val phase: String) : Esp32Event
    data class Progress(val phase: String, val done: Long, val total: Long, val tensorsDone: Int?, val tensorsTotal: Int?) : Esp32Event
    data class Models(
        val running: String?,
        val store: List<StoredModel>,
        val catalog: List<CatalogModel>,
        val storeFree: Long? = null,
        val ramBudget: Long? = null,
    ) : Esp32Event
    data class Token(val text: String) : Esp32Event
    data class Networks(val networks: List<WifiNetwork>) : Esp32Event
    /** A command's end: what it carries depends on the command. */
    data class Done(
        val system: SystemInfo? = null,
        val status: BoardStatus? = null,
        val model: String? = null,
        val sentBytes: Long? = null,
        val seconds: Double? = null,
        val ask: AskStats? = null,
        val wifi: WifiInfo? = null,
    ) : Esp32Event
    data class Error(val code: String, val message: String) : Esp32Event
}

object Esp32Json {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** One stdout line; null for anything that is not an event this app knows. */
    fun parse(line: String): Esp32Event? {
        val o = runCatching { json.parseToJsonElement(line.trim()) as? JsonObject }.getOrNull() ?: return null
        return when (o.str("event")) {
            "ports" -> Esp32Event.Ports(o.arr("ports").mapNotNull { (it as? JsonObject)?.let(::port) })
            "board" -> board(o)?.let { Esp32Event.Board(it) }
            "status" -> o.obj("status")?.let { Esp32Event.Status(status(it)) }
            "phase" -> o.str("phase")?.let { Esp32Event.Phase(it) }
            "progress" -> Esp32Event.Progress(
                o.str("phase") ?: "", o.long("done") ?: 0, o.long("total") ?: 0, o.int("tensors_done"), o.int("tensors_total"),
            )
            "models" -> Esp32Event.Models(
                o.str("running"),
                o.arr("store").mapNotNull { (it as? JsonObject)?.let(::stored) },
                o.arr("catalog").mapNotNull { (it as? JsonObject)?.let(::catalog) },
                o.long("store_free"),
                o.long("ram_budget"),
            )
            "token" -> o.str("text")?.let { Esp32Event.Token(it) }
            "networks" -> Esp32Event.Networks(
                o.arr("networks").mapNotNull { n -> (n as? JsonObject)?.let { WifiNetwork(it.str("ssid") ?: return@let null, it.int("rssi"), it.bool("secure") ?: true) } },
            )
            "done" -> Esp32Event.Done(
                system = o.obj("system")?.let(::system),
                status = o.obj("status")?.let(::status),
                model = o.obj("model")?.str("id") ?: o.str("model"),
                sentBytes = o.long("sent_bytes"),
                seconds = o.double("seconds"),
                ask = if ("tokens" in o || "stopped" in o) {
                    val finish = o.str("finish")
                    AskStats(
                        o.int("tokens"), o.long("first_ms"), o.long("ms"), o.double("tok_s"), o.int("context"),
                        stopped = o.bool("stopped") == true || finish == "cancel",
                        promptTokens = o.int("prompt_tokens"), finish = finish, rolled = o.int("rolled"),
                    )
                } else null,
                wifi = o.obj("wifi")?.let(::wifi),
            )
            "error" -> Esp32Event.Error(o.str("code") ?: "io", o.str("message") ?: "")
            else -> null
        }
    }

    private fun port(o: JsonObject): SerialPort? {
        val p = o.str("port") ?: return null
        val usb = o.obj("usb")?.let { UsbInfo(it.str("vid"), it.str("pid"), it.str("manufacturer"), it.str("product"), it.str("serial")) }
        return SerialPort(p, o.bool("likely") ?: false, usb)
    }

    private fun board(o: JsonObject): BoardInfo? = BoardInfo(
        port = o.str("port"),
        chip = o.str("chip"),
        revision = o.str("revision"),
        flashSize = o.long("flash_size"),
        psram = o.bool("psram"),
        mac = o.str("mac"),
        features = o.arr("features").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        supported = o.bool("supported") ?: true,
        reason = o.str("reason"),
        system = o.obj("system")?.let(::system),
        status = o.obj("status")?.let(::status),
    )

    private fun system(o: JsonObject): SystemInfo? {
        val firmware = o.str("firmware") ?: return null
        return SystemInfo(o.str("name") ?: "CavChat", firmware)
    }

    internal fun status(o: JsonObject): BoardStatus {
        val model = o.obj("model")?.let {
            RunningModel(it.str("id"), it.str("name"), it.int("tensors"), it.long("bytes"), it.int("trained_context"))
        }
        val heap = o.obj("heap")
        val store = o.obj("store")
        return BoardStatus(
            firmware = o.str("firmware"),
            chip = o.str("chip"),
            model = model,
            context = o.obj("engine")?.int("context"),
            heapFree = heap?.long("free"),
            heapTotal = heap?.long("total"),
            storeFree = store?.long("free"),
            storeTensors = store?.int("tensors"),
            wifi = o.obj("wifi")?.let(::wifi),
            busy = o.bool("busy"),
        )
    }

    private fun wifi(o: JsonObject) = WifiInfo(
        mode = WifiMode.parse(o.str("mode")), ssid = o.str("ssid"), ip = o.str("ip"), rssi = o.int("rssi"), apOn = o.bool("ap_on"),
        apSsid = o.str("ap_ssid"), apPassword = o.str("ap_password"), hostname = o.str("hostname"), error = o.str("error"),
    )

    private fun stored(o: JsonObject): StoredModel? = StoredModel(
        o.str("id") ?: return null, o.int("version"), o.str("manifest"), o.long("bytes"), o.bool("whole") ?: false,
        name = o.str("name"), running = o.bool("running") ?: false,
    )

    private fun catalog(o: JsonObject): CatalogModel? {
        val id = o.str("id") ?: return null
        return CatalogModel(
            id = id, name = o.str("name") ?: id, description = o.str("description"), language = o.str("language"),
            version = o.int("version"), bytes = o.long("bytes"), license = o.str("license"),
            samplePrompt = o.str("sample_prompt"), fits = o.bool("fits") ?: true, context = o.int("context"),
            installed = o.bool("installed") ?: false, update = o.bool("update") ?: false,
        )
    }

    private fun JsonObject.prim(k: String): JsonPrimitive? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.str(k: String) = prim(k)?.contentOrNull
    private fun JsonObject.int(k: String) = prim(k)?.intOrNull
    private fun JsonObject.long(k: String) = prim(k)?.longOrNull ?: prim(k)?.doubleOrNull?.toLong()
    private fun JsonObject.double(k: String) = prim(k)?.doubleOrNull
    private fun JsonObject.bool(k: String) = prim(k)?.booleanOrNull
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray).orEmpty()
}
