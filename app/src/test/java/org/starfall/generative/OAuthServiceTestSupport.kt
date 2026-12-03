package org.starfall.generative

import android.content.Intent
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.starfall.generative.shared.subfeatures.auth.logic.OAuthCallbackService

/** Robolectric records foreground start requests without delivering them to the service. */
internal suspend fun <T> withStartedOAuthCallbackService(authorize: suspend () -> T): T = coroutineScope {
    val application = shadowOf(RuntimeEnvironment.getApplication())
    val serviceName = OAuthCallbackService::class.java.name
    val pending = async { authorize() }
    val request = withTimeout(8_000) {
        var start: Intent? = null
        while (start == null && !pending.isCompleted) {
            val next = application.nextStartedService
            if (next?.component?.className == serviceName) start = next
            if (next == null) delay(10)
        }
        start
    } ?: return@coroutineScope pending.await()

    val controller = Robolectric.buildService(OAuthCallbackService::class.java, request).create()
    try {
        controller.get().onStartCommand(request, 0, 1)
        pending.await()
    } finally {
        controller.destroy()
    }
}
