package ro.dunare.widget

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class Place(val lat: Double, val lon: Double, val time: Long, val gps: Boolean)

/** Locația telefonului, fără Google Play Services (doar LocationManager). */
object LocationHelper {
    private const val PREFS = "loc"

    fun hasPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Cea mai bună locație disponibilă acum: fix nou (max 20 s) → ultima cunoscută → salvată → Tulcea. */
    fun best(ctx: Context, tryFresh: Boolean): Place {
        if (hasPermission(ctx)) {
            val loc = (if (tryFresh) fresh(ctx) else null) ?: lastKnown(ctx)
            if (loc != null) {
                val p = Place(loc.latitude, loc.longitude, loc.time, true)
                save(ctx, p); return p
            }
        }
        return saved(ctx) ?: Place(DataSource.DEFAULT_LAT, DataSource.DEFAULT_LON, 0L, false)
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(ctx: Context): Location? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
    }

    @SuppressLint("MissingPermission")
    private fun fresh(ctx: Context): Location? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val provider = when {
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            else -> return null
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val latch = CountDownLatch(1)
        var result: Location? = null
        val exec = Executors.newSingleThreadExecutor()
        val cancel = CancellationSignal()
        runCatching {
            lm.getCurrentLocation(provider, cancel, exec) { l -> result = l; latch.countDown() }
        }.onFailure { latch.countDown() }
        if (!latch.await(20, TimeUnit.SECONDS)) cancel.cancel()
        exec.shutdown()
        return result
    }

    private fun save(ctx: Context, p: Place) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("lat", p.lat.toString()).putString("lon", p.lon.toString())
            .putLong("time", p.time).apply()
    }

    private fun saved(ctx: Context): Place? {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lat = sp.getString("lat", null)?.toDoubleOrNull() ?: return null
        val lon = sp.getString("lon", null)?.toDoubleOrNull() ?: return null
        return Place(lat, lon, sp.getLong("time", 0L), true)
    }

    /** Numele localității (Sulina, Crișan, Sf. Gheorghe...). */
    @Suppress("DEPRECATION")
    fun placeName(ctx: Context, lat: Double, lon: Double): String? = runCatching {
        if (!Geocoder.isPresent()) return null
        val a = Geocoder(ctx, Locale("ro")).getFromLocation(lat, lon, 1)?.firstOrNull() ?: return null
        a.locality ?: a.subLocality ?: a.subAdminArea ?: a.adminArea
    }.getOrNull()
}
