package com.motionvault.app

object NativeMotionCore {
    var loaded: Boolean = false
        private set
    var loadError: String? = null
        private set

    init {
        try {
            System.loadLibrary("motion_core")
            loaded = true
        } catch (t: Throwable) {
            loaded = false
            loadError = t.message ?: t.javaClass.simpleName
        }
    }

    external fun nativeProbeEngines(): String
}
