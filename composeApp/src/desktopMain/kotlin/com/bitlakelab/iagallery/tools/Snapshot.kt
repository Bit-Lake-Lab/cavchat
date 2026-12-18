package com.bitlakelab.iagallery.tools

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
import com.bitlakelab.iagallery.App
import com.bitlakelab.iagallery.Navigator
import com.bitlakelab.iagallery.Route
import com.bitlakelab.iagallery.di.initKoin
import com.bitlakelab.iagallery.platform.desktopModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/**
 * Renders screens of the app without a window, for docs and checks:
 * `./gradlew :composeApp:snapshot --args="OUT_DIR 1100x820 home settings task:llm_chat"`.
 * Uses the data directory in IAG_DATA_DIR (set it to a scratch folder).
 */
fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "snapshots" }).apply { mkdirs() }
    val (w, h) = args.getOrElse(1) { "1100x820" }.split("x").map { it.toInt() }
    val routes = args.drop(2).ifEmpty { listOf("home") }
    initKoin(desktopModule)
    Thread.sleep(1500) // the catalog loads in the background
    // Compose and lifecycles want the main (Swing) thread.
    runBlocking(Dispatchers.Main) { render(out, w, h, routes) }
    System.exit(0)
}

private suspend fun render(out: File, w: Int, h: Int, routes: List<String>) {
    val owner = object : ViewModelStoreOwner, LifecycleOwner {
        override val viewModelStore = ViewModelStore()
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }
    for (name in routes) {
        val route = parse(name)
        val nav = Navigator(if (route == Route.Home) listOf(Route.Home) else listOf(Route.Home, route))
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
        val image = scene.render(t)
        val file = File(out, name.replace(':', '-') + ".png")
        file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        println("wrote $file")
        scene.close()
    }
}

private fun parse(name: String): Route = when {
    name == "home" -> Route.Home
    name == "settings" -> Route.Settings
    name == "models" -> Route.Models()
    name == "benchmark" -> Route.Benchmark()
    name.startsWith("models:") -> Route.Models(name.substringAfter(':'))
    name.startsWith("task:") -> Route.Task(name.substringAfter(':'))
    name.startsWith("info:") -> Route.ModelInfo(name.substringAfter(':'))
    else -> error("unknown route $name")
}
