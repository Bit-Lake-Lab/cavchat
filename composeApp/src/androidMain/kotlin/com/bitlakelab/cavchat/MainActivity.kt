package com.bitlakelab.cavchat

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.koin.android.ext.android.get

class MainActivity : ComponentActivity() {
    private val navigator by lazy { Navigator(Routes.backStack(get<LaunchRequests>().options.route)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) applyLaunch(intent)
        setContent { App(navigator) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyLaunch(intent)?.route?.let { navigator.replaceAll(Route.Home); if (it != Route.Home) navigator.go(it) }
    }

    /**
     * `adb shell am start -n com.bitlakelab.cavchat/.MainActivity --es cavchat-route task:llm_chat --es cavchat-prompt "Hi"`;
     * also `cavchat://open?route=task:llm_chat&prompt=Hi`.
     */
    private fun applyLaunch(intent: Intent?): LaunchOptions? {
        intent ?: return null
        val values = buildMap {
            intent.extras?.keySet()?.filter { it.startsWith("cavchat-") }?.forEach { k ->
                intent.extras?.get(k)?.let { put(k.removePrefix("cavchat-"), it.toString()) }
            }
            intent.data?.takeIf { it.scheme == "cavchat" }?.let { uri ->
                uri.queryParameterNames.forEach { k -> uri.getQueryParameter(k)?.let { put(k, it) } }
            }
        }
        if (values.isEmpty()) return null
        val options = LaunchOptions.fromValues(values)
        get<AppStartup>().apply(options)
        return options
    }
}
