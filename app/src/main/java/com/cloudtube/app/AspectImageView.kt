package com.cloudtube.app

import android.content.Context
import android.util.AttributeSet
import com.google.android.material.imageview.ShapeableImageView

/** Imagem com cantos arredondados na proporção 16:9 (miniaturas de vídeo). */
class AspectImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ShapeableImageView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, width * 9 / 16)
    }
}

/** Imagem quadrada que ocupa o maior quadrado possível no espaço disponível (capa da música). */
class SquareImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ShapeableImageView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = when {
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED -> w
            MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED -> h
            else -> minOf(w, h)
        }
        setMeasuredDimension(size, size)
    }
}
