package com.hdrdualcontroller.app.stream

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

// see ExoPlayer's AspectRatioFrameLayout
class AspectRatioFrameLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null): FrameLayout(context, attrs)
{
	companion object
	{
		private const val MAX_ASPECT_RATIO_DEFORMATION_FRACTION = 0.01f
	}

	var aspectRatio = 0f
		set(value)
		{
			if(field != value)
			{
				field = value
				requestLayout()
			}
		}

	var mode: TransformMode = TransformMode.FIT
		set(value)
		{
			if(field != value)
			{
				field = value
				requestLayout()
			}
		}

	/** 1.0 = full fitted size. XR Glasses Mode uses 0.90–1.00 so the picture sits in the optical sweet spot. */
	var contentScale = 1f
		set(value)
		{
			val next = value.coerceIn(0.90f, 1f)
			if(field != next)
			{
				field = next
				requestLayout()
			}
		}

	var lastUnscaledWidth = 0
		private set
	var lastUnscaledHeight = 0
		private set

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int)
	{
		super.onMeasure(widthMeasureSpec, heightMeasureSpec)
		var width = measuredWidth
		var height = measuredHeight
		if(aspectRatio > 0 && height > 0)
		{
			val viewAspectRatio = width.toFloat() / height
			val aspectDeformation = aspectRatio / viewAspectRatio - 1
			if(Math.abs(aspectDeformation) > MAX_ASPECT_RATIO_DEFORMATION_FRACTION)
			{
				when(mode)
				{
					TransformMode.ZOOM ->
						if(aspectDeformation > 0)
							width = (height * aspectRatio).toInt()
						else
							height = (width / aspectRatio).toInt()
					TransformMode.FIT ->
						if(aspectDeformation > 0)
							height = (width / aspectRatio).toInt()
						else
							width = (height * aspectRatio).toInt()
					TransformMode.STRETCH -> {}
				}
			}
		}
		lastUnscaledWidth = width
		lastUnscaledHeight = height
		if(contentScale < 0.999f)
		{
			width = (width * contentScale).toInt().coerceAtLeast(1)
			height = (height * contentScale).toInt().coerceAtLeast(1)
			super.onMeasure(
				MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
				MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
			)
		}
		else if(width != measuredWidth || height != measuredHeight)
		{
			super.onMeasure(
				MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
				MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
			)
		}
	}
}
