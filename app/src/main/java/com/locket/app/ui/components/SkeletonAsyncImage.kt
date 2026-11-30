package com.locket.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.asImageBitmap
import com.locket.app.model.AvatarFallback
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.painter.ColorPainter
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import com.locket.app.LocketApplication

/**
 * A cheap, static skeleton rather than an animated shimmer per row. No extra
 * network request and no synthetic photo. The existing parent clips its shape.
 */
private class ImageSkeletonPainter(private val visible: State<Boolean>) : Painter() {
    override val intrinsicSize: Size = Size.Unspecified
    override fun DrawScope.onDraw() {
        if (!visible.value || size.width <= 0f || size.height <= 0f) return
        drawRect(Brush.horizontalGradient(
            colors = listOf(Color(0xFF252527), Color(0xFF38383A), Color(0xFF252527)),
            startX = 0f, endX = size.width
        ))
    }
}

@Composable
internal fun SkeletonAsyncImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    placeholder: Painter? = null,
    error: Painter? = null,
    contentScale: ContentScale = ContentScale.Fit,
    onLoading: ((AsyncImagePainter.State.Loading) -> Unit)? = null,
    onSuccess: ((AsyncImagePainter.State.Success) -> Unit)? = null,
    onError: ((AsyncImagePainter.State.Error) -> Unit)? = null,
    showSkeleton: Boolean = true
) {
    val app = LocalContext.current.applicationContext as? LocketApplication
    // All friend/post images keep their normal Coil model and cache behavior.
    // Only a URL belonging to the signed-in user can resolve to the private file.
    val snapshot = if (app != null && model is String && app.sessionManager.isLoggedIn &&
        model == app.sessionManager.currentUser.profilePictureUrl) {
        val current by app.ownAvatarStore.snapshot.collectAsState()
        current
    } else null
    val actualModel = remember(model, snapshot, app) {
        if (app != null && model is String && snapshot != null && snapshot.requestedUrl == model &&
            app.sessionManager.isLoggedIn && snapshot.owner == app.sessionManager.currentUser.uid) {
            snapshot.file ?: if (snapshot.loading) null else model
        } else model
    }
    // Avoid a placeholder flash on a fast RAM/disk hit without restarting the request.
    val loading = remember(actualModel) { mutableStateOf(false) }
    val showLoading = remember(actualModel) { mutableStateOf(false) }
    LaunchedEffect(loading.value, showSkeleton, actualModel) {
        showLoading.value = false
        if (loading.value && showSkeleton) {
            delay(120)
            if (loading.value) showLoading.value = true
        }
    }
    val skeleton = remember(showLoading) { ImageSkeletonPainter(showLoading) }
    val unavailable = remember { ColorPainter(Color(0xFF252527)) }
    AsyncImage(
        model = actualModel,
        contentDescription = contentDescription,
        modifier = modifier,
        placeholder = placeholder ?: skeleton.takeIf { showSkeleton },
        error = error ?: unavailable.takeIf { showSkeleton },
        fallback = placeholder ?: unavailable.takeIf { showSkeleton },
        contentScale = contentScale,
        onLoading = { loading.value = true; onLoading?.invoke(it) },
        onSuccess = { loading.value = false; showLoading.value = false; onSuccess?.invoke(it) },
        onError = { loading.value = false; showLoading.value = false; onError?.invoke(it) }
    )
}

/** Keep the real image and existing cache policy; show initials underneath until available. */
@Composable
internal fun AvatarAsyncImage(
    model: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    name: String = contentDescription.orEmpty()
) {
    val initials = remember(name) { AvatarFallback.initials(name) }
    val fallback = remember(initials) { AvatarFallback.bitmap(name, 128).asImageBitmap() }
    Box(modifier) {
        Image(fallback, contentDescription, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        if (model.isNotBlank()) {
            SkeletonAsyncImage(model, contentDescription, Modifier.fillMaxSize(),
                contentScale = contentScale, showSkeleton = false)
        }
    }
}
