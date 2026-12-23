package engine.audio

interface AudioEngine {
    fun loadSound(path: String): Any
    fun playSound(handle: Any, volume: Float = 1.0f)
    fun dispose()
}
