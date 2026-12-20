package com.bitlakelab.cavchat.tools

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.bitlakelab.cavchat.App
import com.bitlakelab.cavchat.Navigator
import com.bitlakelab.cavchat.Route
import com.bitlakelab.cavchat.LaunchOptions
import com.bitlakelab.cavchat.LaunchRequests
import com.bitlakelab.cavchat.Routes
import com.bitlakelab.cavchat.di.initKoin
import com.bitlakelab.cavchat.platform.desktopModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/**
 * Renders screens of the app without a window, for docs and checks:
 * `./gradlew :composeApp:snapshot --args="OUT_DIR 1100x820 home settings task:llm_chat"`.
 * Uses the data directory in CAVCHAT_DATA_DIR (set it to a scratch folder).
 *
 * Launch options (`--cavchat-route=...`, `--cavchat-prompt=...`, see Launch.kt) apply as in the app, and
 * `--wait=<seconds>` keeps each screen running that long before the picture (a download, an
 * answer): `... task:llm_chat:gemma-3-1b-it --cavchat-download=1 --cavchat-prompt=Hi --wait=120`.
 * `--open=<conversation id>` opens a saved conversation in its chat screen (home, for AI Chat).
 * A Tools route takes a scene after `@` (`tools:converter@progress`): the tool on a stand-in, stopped
 * in that state (see [SnapshotScenes]).
 */
fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "snapshots" }).apply { mkdirs() }
    val (w, h) = args.getOrElse(1) { "1100x820" }.split("x").map { it.toInt() }
    val rest = args.drop(2)
    val routes = rest.filterNot { it.startsWith("--") }.ifEmpty { listOf("home") }
    val waitSeconds = rest.firstOrNull { it.startsWith("--wait=") }?.substringAfter('=')?.toInt() ?: 0
    val options = LaunchOptions.parse(rest)
    openArg = rest.firstOrNull { it.startsWith("--open=") }?.substringAfter('=')
    if (options.values.isNotEmpty()) println("launch: route=${options.route} prompt=${options.prompt} keys=${options.values.keys}")
    initKoin(desktopModule, options)
    Thread.sleep(1500) // the catalog loads in the background
    // Compose and lifecycles want the main (Swing) thread.
    runBlocking(Dispatchers.Main) { render(out, w, h, routes, waitSeconds, options) }
    System.exit(0)
}

private suspend fun render(out: File, w: Int, h: Int, routes: List<String>, waitSeconds: Int, options: LaunchOptions) {
    val owner = object : ViewModelStoreOwner, LifecycleOwner {
        override val viewModelStore = ViewModelStore()
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }
    val openId = openArg
    for (name in routes) {
        val route = parse(name.substringBefore('@'))
        SnapshotScenes.apply(name.substringBefore('@'), name.substringAfter('@', "").ifEmpty { null })
        openId?.let { id ->
            val store = org.koin.mp.KoinPlatform.getKoin().get<com.bitlakelab.cavchat.feature.chat.ConversationStore>()
            store.listAll().firstOrNull { it.id == id }?.let { c ->
                store.sessions.request(c.taskId, com.bitlakelab.cavchat.feature.chat.ChatRequest.Open(c.id))
            } ?: println("no conversation $id")
        }
        val nav = Navigator(Routes.backStack(route))
        // the screen takes the launch prompt when the launch "opened" it
        org.koin.mp.KoinPlatform.getKoin().get<LaunchRequests>().set(options.copy(route = route))
        val scene = ImageComposeScene(w, h, Density(1.5f)) {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalLifecycleOwner provides owner) {
                App(nav)
            }
        }
        var t = 0L
        repeat(90) {
            scene.render(t)
            t += 16_000_000L
            if (it % 10 == 0) delay(50)
        }
        repeat(waitSeconds * 10) {
            delay(100)
            scene.render(t)
            t += 100_000_000L
        }
        val image = scene.render(t)
        val file = File(out, name.replace(':', '-').replace('@', '-') + ".png")
        file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        println("wrote $file")
        scene.close()
    }
}

private var openArg: String? = null

private fun parse(name: String): Route = Routes.parse(name) ?: error("unknown route $name")
