package nl.fontys.foodcompass

import android.app.Application

class FoodCompassApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
