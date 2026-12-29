package th.fakegps

import android.content.Context
import org.json.JSONObject

/**
 * พื้นที่ที่ยอมให้จำลองพิกัด:
 * แผ่นดินไทย + ทะเลห่างชายฝั่งไทยไม่เกิน ~55 กม. (ครอบคลุมเกาะเล็กอย่างเกาะเต่า เกาะหลีเป๊ะ)
 * แต่ต้องห่างแผ่นดินประเทศอื่นอย่างน้อย ~5 กม. ทางทะเล
 *
 * ข้อมูลจาก Natural Earth 1:10m (public domain) ทำให้เรียบแล้ว แนวชายแดนบนบกคลาดได้ราว 1–2 กม.
 * ไฟล์ assets/thailand.json: { bbox:[minLon,minLat,maxLon,maxLat], rings:[[[lon,lat],...],...] }
 * ใช้กฎคู่-คี่ (even-odd) กับทุก ring จึงรองรับรูโหว่ในพื้นที่ได้
 */
object ThailandArea {

    /** [minLon, minLat, maxLon, maxLat] */
    var bbox: DoubleArray = doubleArrayOf(97.3, 5.6, 105.7, 20.5)
        private set

    private var rings: List<DoubleArray> = emptyList()      // lon0, lat0, lon1, lat1, ...
    private var ringBoxes: List<DoubleArray> = emptyList()  // minLon, minLat, maxLon, maxLat
    @Volatile private var loaded = false

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        val text = context.applicationContext.assets.open("thailand.json")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = JSONObject(text)

        val b = root.getJSONArray("bbox")
        bbox = DoubleArray(4) { b.getDouble(it) }

        val arr = root.getJSONArray("rings")
        val list = ArrayList<DoubleArray>(arr.length())
        val boxes = ArrayList<DoubleArray>(arr.length())
        for (r in 0 until arr.length()) {
            val ring = arr.getJSONArray(r)
            val pts = DoubleArray(ring.length() * 2)
            var minX = Double.MAX_VALUE
            var minY = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE
            var maxY = -Double.MAX_VALUE
            for (i in 0 until ring.length()) {
                val pt = ring.getJSONArray(i)
                val x = pt.getDouble(0)
                val y = pt.getDouble(1)
                pts[i * 2] = x
                pts[i * 2 + 1] = y
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            list.add(pts)
            boxes.add(doubleArrayOf(minX, minY, maxX, maxY))
        }
        rings = list
        ringBoxes = boxes
        loaded = true
    }

    fun contains(context: Context, lat: Double, lon: Double): Boolean {
        load(context)
        return containsLoaded(lat, lon)
    }

    private fun containsLoaded(lat: Double, lon: Double): Boolean {
        if (lat.isNaN() || lon.isNaN()) return false
        if (lon < bbox[0] || lon > bbox[2] || lat < bbox[1] || lat > bbox[3]) return false
        var inside = false
        for (k in rings.indices) {
            val box = ringBoxes[k]
            // ring ปิดที่ไม่ครอบจุด ให้ผลคู่-คี่เป็นคู่เสมอ ข้ามได้
            if (lon < box[0] || lon > box[2] || lat < box[1] || lat > box[3]) continue
            val p = rings[k]
            val n = p.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = p[i * 2]
                val yi = p[i * 2 + 1]
                val xj = p[j * 2]
                val yj = p[j * 2 + 1]
                if ((yi > lat) != (yj > lat) &&
                    lon < (xj - xi) * (lat - yi) / (yj - yi) + xi
                ) {
                    inside = !inside
                }
                j = i
            }
        }
        return inside
    }
}
