package app.switchboard.platform

import app.switchboard.core.MxcFetcher
import app.switchboard.core.MxcKeyer
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache

/** Coil image loader for Matrix media. */
object MediaLoader : SingletonImageLoader.Factory {
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                // Decode at the downloaded size; Compose then scales smoothly when drawing.
                // (Coil's own resize on desktop doesn't smooth, so small icons looked jagged.)
                add(coil3.intercept.Interceptor { chain -> chain.withSize(coil3.size.Size.ORIGINAL).proceed() })
                add(MxcKeyer())
                add(MxcFetcher.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(256L * 1024 * 1024).build() }
            .build()
}
