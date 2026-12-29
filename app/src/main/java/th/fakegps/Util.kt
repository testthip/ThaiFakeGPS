package th.fakegps

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.provider.Settings
import java.util.Locale

fun formatLatLon(lat: Double, lon: Double): String =
    if (lat.isNaN() || lon.isNaN()) "-" else String.format(Locale.US, "%.5f, %.5f", lat, lon)

private val DECIMAL_PAIR = Regex("""(-?\d{1,3}\.\d+)\s*,\s*(-?\d{1,3}\.\d+)""")
private val ANY_PAIR = Regex("""(-?\d{1,3}(?:\.\d+)?)\s*[,\s]\s*(-?\d{1,3}(?:\.\d+)?)""")

/** อ่านพิกัดแบบ "13.7563, 100.5018" (ก๊อปจาก Google Maps ได้) หรือ "13.7563 100.5018" */
fun parseLatLon(text: String): Pair<Double, Double>? {
    val m = DECIMAL_PAIR.find(text) ?: ANY_PAIR.find(text) ?: return null
    val a = m.groupValues[1].toDoubleOrNull() ?: return null
    val b = m.groupValues[2].toDoubleOrNull() ?: return null
    return a to b
}

/** แอพนี้ถูกเลือกเป็น "แอพจำลองตำแหน่ง" ในตัวเลือกนักพัฒนาแล้วหรือยัง (บางรอมอาจรายงานไม่ตรง) */
@Suppress("DEPRECATION")
fun isSelectedMockApp(context: Context): Boolean {
    val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
    return try {
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), context.packageName)
        } else {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        false
    }
}

fun isDeveloperOptionsOn(context: Context): Boolean =
    Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
