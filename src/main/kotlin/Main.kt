import engine.gui.GuiButton
import engine.gui.Rect

fun main() {
    val playButton = GuiButton(
        bounds = Rect(100f, 100f, 300f, 120f),
        onClick = { println("Windows button clicked!") }
    )
    playButton.onPointerDown(150f, 150f)
    playButton.onPointerUp(150f, 150f)
}
