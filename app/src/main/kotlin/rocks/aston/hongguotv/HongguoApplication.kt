package rocks.aston.hongguotv

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import rocks.aston.hongguotv.core.data.catalog.coverFallback

class HongguoApplication : Application(), SingletonImageLoader.Factory {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun newImageLoader(context: Context) = ImageLoader.Builder(context)
        .components { add(TvCoverInterceptor) }
        .build()
}

// Some TV decoders report success for HEIC even when the right columns are green.
// Resolve before Coil's memory cache, including URLs restored from library storage.
private object TvCoverInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data as? String
        val alternate = url?.takeIf { it.contains(".heic", ignoreCase = true) }?.let(::coverFallback)
            ?: return chain.proceed()
        val result = chain.withRequest(request.newBuilder().data(alternate).build()).proceed()
        return if (result is ErrorResult) chain.proceed() else result
    }
}
