package rocks.aston.hongguotv

import android.app.Application

class HongguoApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
