package io.meshdriving.app

import android.app.Application
import io.meshdriving.app.service.AppController

class MeshDrivingApp : Application() {
    lateinit var controller: AppController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = AppController(this)
        controller.start()
    }
}
