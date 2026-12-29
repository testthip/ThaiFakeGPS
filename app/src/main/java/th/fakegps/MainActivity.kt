package th.fakegps

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.io.File

class MainActivity : AppCompatActivity(), MockLocationService.Listener {

    private data class Place(val name: String, val lat: Double, val lon: Double)

    private val presets = listOf(
        Place("กรุงเทพฯ", 13.7563, 100.5018),
        Place("เชียงใหม่", 18.7883, 98.9853),
        Place("ขอนแก่น", 16.4419, 102.8360),
        Place("พัทยา", 12.9236, 100.8825),
        Place("หัวหิน", 12.5684, 99.9577),
        Place("ภูเก็ต", 7.8804, 98.3923),
        Place("หาดใหญ่", 7.0084, 100.4747),
    )

    private lateinit var prefs: SharedPreferences
    private lateinit var map: MapView
    private lateinit var marker: Marker
    private lateinit var status: TextView
    private lateinit var banner: View
    private lateinit var coordInput: EditText
    private lateinit var btnToggle: MaterialButton
    private var myLocation: MyLocationNewOverlay? = null
    private var selected: GeoPoint? = null
    private var startAfterPermission = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasLocationPermission()) {
            enableMyLocation()
            if (startAfterPermission) startMock()
        } else if (startAfterPermission) {
            toast(getString(R.string.need_location_permission))
        }
        startAfterPermission = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("settings", MODE_PRIVATE)

        // osmdroid ต้องตั้งค่าก่อนสร้าง MapView
        Configuration.getInstance().apply {
            load(applicationContext, prefs)
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles")
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        applyInsets()

        status = findViewById(R.id.status)
        banner = findViewById(R.id.banner)
        coordInput = findViewById(R.id.coordInput)
        btnToggle = findViewById(R.id.btnToggle)
        map = findViewById(R.id.map)

        setupMap()
        setupPresets()

        findViewById<MaterialButton>(R.id.btnDevSettings).setOnClickListener { openDeveloperOptions() }
        findViewById<MaterialButton>(R.id.btnGo).setOnClickListener { goToTypedCoords() }
        coordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                goToTypedCoords()
                true
            } else {
                false
            }
        }
        btnToggle.setOnClickListener {
            if (MockLocationService.isRunning) MockLocationService.stop(this) else startMock()
        }

        restorePoint()
        if (hasLocationPermission()) enableMyLocation() else permissionLauncher.launch(permissionsToAsk())
        updateUi()
    }

    override fun onStart() {
        super.onStart()
        MockLocationService.listener = this
        updateUi()
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        myLocation?.enableMyLocation()
        updateUi()
    }

    override fun onPause() {
        myLocation?.disableMyLocation()
        map.onPause()
        super.onPause()
    }

    override fun onStop() {
        if (MockLocationService.listener === this) MockLocationService.listener = null
        super.onStop()
    }

    override fun onMockStateChanged(running: Boolean, error: MockLocationService.Error?) {
        updateUi()
        if (error == null) return
        if (error == MockLocationService.Error.NOT_MOCK_APP) {
            showSetupDialog(allowTryAnyway = false)
        } else {
            toast(MockLocationService.errorMessage(this, error), long = true)
        }
    }

    // ---------- แผนที่ ----------

    private fun setupMap() {
        ThailandArea.load(this)
        val b = ThailandArea.bbox // minLon, minLat, maxLon, maxLat

        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.setMinZoomLevel(5.0)
        map.setMaxZoomLevel(19.0)
        // เลื่อนแผนที่ได้แค่รอบ ๆ ประเทศไทย
        map.setScrollableAreaLimitDouble(BoundingBox(b[3] + 0.5, b[2] + 0.5, b[1] - 0.5, b[0] - 0.5))
        map.controller.setZoom(6.0)
        map.controller.setCenter(GeoPoint(13.0, 101.0))

        marker = Marker(map).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            setOnMarkerClickListener { _, _ -> true } // ไม่ต้องเปิดกล่องข้อความ
        }

        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                selectPoint(p.latitude, p.longitude, moveCamera = false)
                return true
            }

            override fun longPressHelper(p: GeoPoint): Boolean = false
        }))
    }

    private fun setupPresets() {
        val container = findViewById<LinearLayout>(R.id.presets)
        val gap = (6 * resources.displayMetrics.density).toInt()
        for (place in presets) {
            val btn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            btn.text = place.name
            btn.setOnClickListener { selectPoint(place.lat, place.lon, moveCamera = true) }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.marginEnd = gap
            container.addView(btn, lp)
        }
    }

    private fun enableMyLocation() {
        if (myLocation != null) return
        // จุดสีน้ำเงินของ "ตำแหน่งเครื่อง" ตอนจำลองอยู่จะย้ายไปจุดปลอม ใช้เช็คว่าทำงานได้
        myLocation = MyLocationNewOverlay(GpsMyLocationProvider(this), map).also {
            map.overlays.add(it)
        }
    }

    /** เลือกจุด ถ้ากำลังจำลองอยู่จะย้ายตำแหน่งปลอมไปจุดใหม่ทันที */
    private fun selectPoint(
        lat: Double,
        lon: Double,
        moveCamera: Boolean,
        pushToService: Boolean = true
    ): Boolean {
        if (!ThailandArea.contains(this, lat, lon)) {
            toast(getString(R.string.outside_thailand))
            return false
        }
        val p = GeoPoint(lat, lon)
        selected = p
        marker.position = p
        if (!map.overlays.contains(marker)) map.overlays.add(marker)
        map.invalidate()
        if (moveCamera) {
            if (map.width == 0) {
                map.controller.setZoom(15.0)
                map.controller.setCenter(p)
            } else {
                map.controller.animateTo(p, 15.0, 700L)
            }
        }
        prefs.edit().putString(KEY_LAST_POINT, "$lat,$lon").apply()
        if (pushToService && MockLocationService.isRunning) MockLocationService.start(this, lat, lon)
        updateUi()
        return true
    }

    private fun restorePoint() {
        if (MockLocationService.isRunning && !MockLocationService.currentLat.isNaN()) {
            selectPoint(
                MockLocationService.currentLat, MockLocationService.currentLon,
                moveCamera = true, pushToService = false
            )
            return
        }
        val saved = prefs.getString(KEY_LAST_POINT, null) ?: return
        val parts = saved.split(",")
        val lat = parts.getOrNull(0)?.toDoubleOrNull() ?: return
        val lon = parts.getOrNull(1)?.toDoubleOrNull() ?: return
        selectPoint(lat, lon, moveCamera = true, pushToService = false)
    }

    private fun goToTypedCoords() {
        val parsed = parseLatLon(coordInput.text.toString())
        if (parsed == null) {
            toast(getString(R.string.bad_coords))
            return
        }
        var (lat, lon) = parsed
        // เผื่อใส่สลับเป็น (ลองจิจูด, ละติจูด)
        if (!ThailandArea.contains(this, lat, lon) && ThailandArea.contains(this, lon, lat)) {
            val t = lat
            lat = lon
            lon = t
        }
        if (selectPoint(lat, lon, moveCamera = true)) hideKeyboard()
    }

    // ---------- เริ่ม/หยุด ----------

    private fun startMock() {
        val p = selected ?: run {
            toast(getString(R.string.pick_first))
            return
        }
        if (!hasLocationPermission()) {
            startAfterPermission = true
            permissionLauncher.launch(permissionsToAsk())
            return
        }
        if (!isSelectedMockApp(this)) {
            showSetupDialog(allowTryAnyway = true)
            return
        }
        MockLocationService.start(this, p.latitude, p.longitude)
    }

    private fun showSetupDialog(allowTryAnyway: Boolean) {
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.setup_title)
            .setMessage(R.string.setup_message)
            .setPositiveButton(R.string.open_dev_settings) { _, _ -> openDeveloperOptions() }
            .setNegativeButton(android.R.string.cancel, null)
        if (allowTryAnyway) {
            // บางรอมรายงานสถานะไม่ตรง ให้ลองเริ่มได้ ถ้าไม่ได้จริงจะเด้งแจ้งกลับมา
            builder.setNeutralButton(R.string.try_anyway) { _, _ ->
                selected?.let { MockLocationService.start(this, it.latitude, it.longitude) }
            }
        }
        builder.show()
    }

    private fun openDeveloperOptions() {
        if (isDeveloperOptionsOn(this) &&
            launchSafely(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        ) {
            return
        }
        toast(getString(R.string.enable_dev_hint), long = true)
        if (!launchSafely(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))) {
            launchSafely(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun launchSafely(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    // ---------- UI ----------

    private fun updateUi() {
        if (!::btnToggle.isInitialized) return
        val running = MockLocationService.isRunning
        val p = selected
        status.text = when {
            p == null -> getString(R.string.status_none)
            running -> getString(R.string.status_running, formatLatLon(p.latitude, p.longitude))
            else -> getString(R.string.status_selected, formatLatLon(p.latitude, p.longitude))
        }
        btnToggle.setText(if (running) R.string.stop else R.string.start)
        btnToggle.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, if (running) R.color.stop_red else R.color.start_green)
        )
        banner.isVisible = !isSelectedMockApp(this)
    }

    private fun applyInsets() {
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = maxOf(bars.bottom, ime.bottom)
            )
            WindowInsetsCompat.CONSUMED
        }
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun hideKeyboard() {
        coordInput.clearFocus()
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(coordInput.windowToken, 0)
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun permissionsToAsk(): Array<String> {
        val list = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        return list.toTypedArray()
    }

    private fun toast(msg: String, long: Boolean = false) {
        Toast.makeText(this, msg, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val KEY_LAST_POINT = "last_point"
    }
}
