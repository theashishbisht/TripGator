package app.tripgator.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import app.tripgator.R
import app.tripgator.data.RiderMarker

/** Picture for a rider marker; null = the map's ordinary dot. */
val RiderMarker.drawable: Int?
    get() = when (this) {
        RiderMarker.DOT -> null
        RiderMarker.BIKE -> R.drawable.rider_bike
        RiderMarker.ARROW -> R.drawable.rider_arrow
        RiderMarker.CUBE -> R.drawable.rider_cube
    }

/** Both maps need the picture as a bitmap. */
fun RiderMarker.bitmap(context: Context): Bitmap? = drawable?.let { ContextCompat.getDrawable(context, it)!!.toBitmap() }
