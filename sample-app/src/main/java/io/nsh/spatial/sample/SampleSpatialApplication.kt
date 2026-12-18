package io.nsh.spatial.sample

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import io.nsh.spatial.pico.PicoSpatialRuntime
import io.nsh.spatial.pico.mountNshSpatialApp

class SampleSpatialApplication : Application() {
    lateinit var spatialRuntime: PicoSpatialRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        spatialRuntime = PicoSpatialRuntime(this)
        spatialRuntime.bindMainActivityClass(LaunchActivity::class.java)
        spatialRuntime.session.nshView.setParams(spatialRuntime.buildSpatialCapabilities())
        spatialRuntime.session.nshView.loadAssetBundle("nsh")
        launch {
            mountNshSpatialApp(spatialRuntime)
        }
    }
}
