package com.sakib.mymoviehouse.download

object PlatformRustEngineBridge : RustEngineBridge {

    override fun isAvailable(): Boolean = false

    override fun engineVersion(): String = "disabled (rustEnabled=false)"

    override fun start(job: RustJobSpec, listener: RustListener) {
        listener.onError(
            "INTERNAL",
            "Native Rust engine is not compiled in this local build (rustEnabled=false).",
        )
    }

    override fun resume(job: RustJobSpec, listener: RustListener) {
        listener.onError(
            "INTERNAL",
            "Native Rust engine is not compiled in this local build (rustEnabled=false).",
        )
    }

    override fun pause(id: String): Boolean = false

    override fun cancel(id: String): Boolean = false
}
