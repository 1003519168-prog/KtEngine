package engine.gui

data class Rect(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun contains(px: Float, py: Float): Boolean =
        px >= x && px <= x + width && py >= y && py <= y + height
}

class GuiButton(val bounds: Rect, val onClick: () -> Unit) {
    private var pressed = false

    fun onPointerDown(x: Float, y: Float): Boolean {
        if (bounds.contains(x, y)) {
            pressed = true
            return true
        }
        return false
    }

    fun onPointerUp(x: Float, y: Float) {
        if (pressed && bounds.contains(x, y)) {
            onClick()
        }
        pressed = false
    }
}
