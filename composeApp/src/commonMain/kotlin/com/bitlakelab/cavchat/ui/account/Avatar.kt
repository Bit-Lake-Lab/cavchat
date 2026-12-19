package com.bitlakelab.cavchat.ui.account

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitlakelab.cavchat.account.AccountProfile
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import io.ktor.http.isSuccess
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.koin.compose.koinInject

/**
 * The account's picture in a circle: the provider's photo (Google gives one), else the name's
 * initial (Apple gives no photo); signed out ([profile] null), a person outline.
 */
@Composable
fun Avatar(profile: AccountProfile?, size: Int = 32, modifier: Modifier = Modifier) {
    val photo = rememberPhoto(profile?.photoUrl)
    Box(
        modifier.size(size.dp).clip(CircleShape).background(
            if (profile == null) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.primaryContainer,
        ),
        contentAlignment = Alignment.Center,
    ) {
        when {
            photo != null -> Image(photo, null, Modifier.size(size.dp).testTag("avatar-photo"), contentScale = ContentScale.Crop)
            profile != null -> Text(
                profile.initial, fontSize = (size * 0.42f).sp, style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.testTag("avatar-initial"),
            )
            else -> Icon(Icons.Outlined.Person, null, Modifier.size((size * 0.6f).dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The account's picture, fetched once signed in; null (the initial shows) when it cannot be. */
@Composable
fun rememberPhoto(url: String?): ImageBitmap? {
    val http = koinInject<HttpClient>()
    val photo by produceState<ImageBitmap?>(null, url) {
        value = url?.takeIf { it.startsWith("https://") }?.let { u ->
            runCatching {
                val r = http.get(u)
                if (r.status.isSuccess()) r.readRawBytes().decodeToImageBitmap() else null
            }.getOrNull()
        }
    }
    return photo
}
