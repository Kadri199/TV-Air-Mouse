package dz.kadri.tvairmouse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

class CursorView(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF101010.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * resources.displayMetrics.density
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        val pointer = Path().apply {
            moveTo(3f * d, 2f * d)
            lineTo(3f * d, 30f * d)
            lineTo(10f * d, 23f * d)
            lineTo(16f * d, 35f * d)
            lineTo(21f * d, 32f * d)
            lineTo(15f * d, 20f * d)
            lineTo(25f * d, 19f * d)
            close()
        }
        canvas.drawPath(pointer, fill)
        canvas.drawPath(pointer, outline)
    }
}
