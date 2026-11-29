package com.locket.app.ui.components

import android.content.Context
import coil.request.ImageRequest

/** Separate decoded variants but retain the same encoded disk entry and exact signed URL. */
internal fun photoMemoryKey(url: String, sizePx: Int): String =
    "locket:photo:${sizePx.coerceAtLeast(1)}:$url"

internal fun photoRequest(context: Context, url: String, sizePx: Int): ImageRequest.Builder =
    ImageRequest.Builder(context).data(url).size(sizePx.coerceAtLeast(1))
        .memoryCacheKey(photoMemoryKey(url, sizePx))
        .crossfade(false)
