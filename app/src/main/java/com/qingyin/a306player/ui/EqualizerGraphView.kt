package com.qingyin.a306player.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.qingyin.a306player.R

/** Display only: the large seek control below the graph owns accessible touch adjustment. */
class EqualizerGraphView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var bands = IntArray(10)
    var selectedBand = 0
        set(value) { field = value; invalidate() }
    fun setBands(values: IntArray) { bands = values.copyOf(); invalidate() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        val left = 10*d; val right = width-10*d; val top = 12*d; val bottom = height-24*d
        val middle = (top+bottom)/2
        paint.strokeWidth = d
        paint.color = context.getColor(R.color.line)
        for (i in 0..4) { val y = top+(bottom-top)*i/4; canvas.drawLine(left,y,right,y,paint) }
        path.reset()
        for (i in bands.indices) {
            val x = left+(right-left)*i/9
            val y = middle-bands[i].coerceIn(-1200,1200)/1200f*(bottom-top)/2
            if (i==0) path.moveTo(x,y) else path.lineTo(x,y)
        }
        paint.color = context.getColor(R.color.accent); paint.style = Paint.Style.STROKE; paint.strokeWidth = 2*d
        canvas.drawPath(path,paint); paint.style=Paint.Style.FILL
        for (i in bands.indices) {
            val x=left+(right-left)*i/9; val y=middle-bands[i]/1200f*(bottom-top)/2
            canvas.drawCircle(x,y,if (i==selectedBand) 5*d else 2*d,paint)
        }
        paint.color=context.getColor(R.color.text_secondary); paint.textSize=10*resources.displayMetrics.scaledDensity
        canvas.drawText("31 Hz",left,height-4*d,paint)
        paint.textAlign=Paint.Align.CENTER; canvas.drawText("1 kHz",left+(right-left)*5/9,height-4*d,paint)
        paint.textAlign=Paint.Align.RIGHT; canvas.drawText("16 kHz",right,height-4*d,paint); paint.textAlign=Paint.Align.LEFT
    }
}
