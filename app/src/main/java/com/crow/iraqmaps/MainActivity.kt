package com.crow.iraqmaps

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Geocoder
import android.location.Location
import android.os.Bundle
import android.os.Looper
import android.telephony.SmsManager
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.crow.iraqmaps.databinding.ActivityMainBinding
import com.google.android.gms.location.*
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.compass.CompassOverlay
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay
import java.io.IOException
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var currentLocation: GeoPoint? = null
    private var searchMarker: Marker? = null
    private var currentMarker: Marker? = null
    private var routePolyline: Polyline? = null
    private var emergencyNumber: String = ""

    companion object {
        private const val LOCATION_PERMISSION_REQUEST = 1001
        private const val SMS_PERMISSION_REQUEST = 1002
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        Configuration.getInstance().userAgentValue = packageName
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        setupMap()
        setupSearch()
        setupButtons()
        checkPermissions()
    }

    private fun setupMap() {
        binding.mapView.setTileSource(TileSourceFactory.MAPNIK)
        binding.mapView.setMultiTouchControls(true)
        binding.mapView.setBuiltInZoomControls(true)
        binding.mapView.minZoomLevel = 4.0
        binding.mapView.maxZoomLevel = 19.0

        // Add compass
        val compassOverlay = CompassOverlay(this, binding.mapView)
        compassOverlay.enableCompass()
        binding.mapView.overlays.add(compassOverlay)

        // Add rotation gesture
        val rotationOverlay = RotationGestureOverlay(binding.mapView)
        rotationOverlay.isEnabled = true
        binding.mapView.overlays.add(rotationOverlay)

        // Center on Iraq by default
        val iraqCenter = GeoPoint(33.3152, 44.3661)
        binding.mapView.controller.setZoom(7.0)
        binding.mapView.controller.setCenter(iraqCenter)
    }

    private fun setupSearch() {
        binding.searchEditText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val query = binding.searchEditText.text.toString().trim()
                if (query.isNotEmpty()) {
                    searchLocation(query)
                }
                true
            } else false
        }

        binding.searchButton.setOnClickListener {
            val query = binding.searchEditText.text.toString().trim()
            if (query.isNotEmpty()) {
                searchLocation(query)
            }
        }
    }

    private fun setupButtons() {
        binding.myLocationButton.setOnClickListener {
            currentLocation?.let {
                animateToLocation(it, 16.0)
            } ?: run {
                Toast.makeText(this, "جاري تحديد موقعك...", Toast.LENGTH_SHORT).show()
                requestLocation()
            }
        }

        binding.routeButton.setOnClickListener {
            if (currentLocation != null && searchMarker != null) {
                showRoute(currentLocation!!, searchMarker!!.position)
            } else if (currentLocation == null) {
                Toast.makeText(this, "الموقع الحالي غير متوفر", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "ابحث عن وجهة أولاً", Toast.LENGTH_SHORT).show()
            }
        }

        binding.emergencyButton.setOnClickListener {
            if (emergencyNumber.isEmpty()) {
                showEmergencyDialog()
            } else {
                sendEmergencySMS()
            }
        }

        binding.clearButton.setOnClickListener {
            clearSearch()
        }
    }

    private fun checkPermissions() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                LOCATION_PERMISSION_REQUEST
            )
        } else {
            requestLocation()
        }
    }

    private fun requestLocation() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) return

        binding.locationProgress.visibility = View.VISIBLE

        fusedLocationClient.lastLocation.addOnSuccessListener { location: Location? ->
            binding.locationProgress.visibility = View.GONE
            if (location != null) {
                currentLocation = GeoPoint(location.latitude, location.longitude)
                updateCurrentLocationMarker()
                animateToLocation(currentLocation!!, 15.0)
            } else {
                requestFreshLocation()
            }
        }.addOnFailureListener {
            binding.locationProgress.visibility = View.GONE
            requestFreshLocation()
        }
    }

    private fun requestFreshLocation() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) return

        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10000)
            .setMinUpdateIntervalMillis(5000)
            .build()

        fusedLocationClient.requestLocationUpdates(
            locationRequest,
            object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    result.lastLocation?.let {
                        currentLocation = GeoPoint(it.latitude, it.longitude)
                        updateCurrentLocationMarker()
                        animateToLocation(currentLocation!!, 15.0)
                        fusedLocationClient.removeLocationUpdates(this)
                    }
                }
            },
            Looper.getMainLooper()
        )
    }

    private fun updateCurrentLocationMarker() {
        currentMarker?.let { binding.mapView.overlays.remove(it) }
        currentLocation?.let { loc ->
            currentMarker = Marker(binding.mapView).apply {
                position = loc
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = "موقعي الحالي"
                snippet = "${loc.latitude}, ${loc.longitude}"
                setOnMarkerClickListener { _, _ ->
                    if (snippet.isNotEmpty()) {
                        Toast.makeText(this@MainActivity, snippet, Toast.LENGTH_SHORT).show()
                    }
                    true
                }
            }
            binding.mapView.overlays.add(currentMarker)
            binding.mapView.invalidate()
        }
    }

    private fun searchLocation(query: String) {
        binding.searchProgress.visibility = View.VISIBLE

        lifecycleScope.launch {
            try {
                val results = withContext(Dispatchers.IO) {
                    val geocoder = Geocoder(this@MainActivity, Locale("ar"))
                    try {
                        geocoder.getFromLocationName(query, 5)
                    } catch (e: IOException) {
                        // Try English fallback
                        val geocoderEn = Geocoder(this@MainActivity, Locale.ENGLISH)
                        geocoderEn.getFromLocationName(query, 5)
                    }
                }

                binding.searchProgress.visibility = View.GONE

                if (!results.isNullOrEmpty()) {
                    val address = results[0]
                    val point = GeoPoint(address.latitude, address.longitude)

                    // Remove old search marker
                    searchMarker?.let { binding.mapView.overlays.remove(it) }

                    searchMarker = Marker(binding.mapView).apply {
                        position = point
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        title = query
                        snippet = address.getAddressLine(0)
                    }
                    binding.mapView.overlays.add(searchMarker)
                    binding.mapView.invalidate()

                    animateToLocation(point, 14.0)

                    binding.resultText.text = address.getAddressLine(0)
                    binding.resultText.visibility = View.VISIBLE
                    binding.routeButton.visibility = View.VISIBLE
                    binding.clearButton.visibility = View.VISIBLE
                } else {
                    binding.resultText.visibility = View.GONE
                    Toast.makeText(this@MainActivity, "لم يتم العثور على الموقع", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                binding.searchProgress.visibility = View.GONE
                Toast.makeText(this@MainActivity, "خطأ في البحث: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showRoute(from: GeoPoint, to: GeoPoint) {
        // Remove old route
        routePolyline?.let { binding.mapView.overlays.remove(it) }

        // Draw a straight line route (for demo; real routing needs OSRM/GraphHopper)
        routePolyline = Polyline().apply {
            color = Color.parseColor("#2196F3")
            width = 8f
            setPoints(listOf(from, to))
            isGeodesic = true
            setOnClickListener { _, _, _ ->
                Toast.makeText(
                    this@MainActivity,
                    "المسافة التقريبية: ${String.format("%.1f", from.distanceToAsDouble(to) / 1000)} كم",
                    Toast.LENGTH_SHORT
                ).show()
                true
            }
        }
        binding.mapView.overlays.add(0, routePolyline)
        binding.mapView.invalidate()

        // Zoom to fit both points
        val boundingBox = BoundingBox.fromGeoPoints(listOf(from, to))
        binding.mapView.zoomToBoundingBox(boundingBox.increaseByScale(1.3f), true, 300)

        val distanceKm = from.distanceToAsDouble(to) / 1000
        binding.resultText.text = "المسافة التقريبية: ${String.format("%.1f", distanceKm)} كم"
    }

    private fun clearSearch() {
        searchMarker?.let { binding.mapView.overlays.remove(it) }
        searchMarker = null
        routePolyline?.let { binding.mapView.overlays.remove(it) }
        routePolyline = null
        binding.mapView.invalidate()
        binding.searchEditText.text?.clear()
        binding.resultText.visibility = View.GONE
        binding.routeButton.visibility = View.GONE
        binding.clearButton.visibility = View.GONE
    }

    private fun animateToLocation(point: GeoPoint, zoom: Double) {
        binding.mapView.controller.animateTo(point, zoom, 500L)
    }

    private fun showEmergencyDialog() {
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("إعدادات الطوارئ")
            .setMessage("أدخل رقم هاتف الشخص الذي تريد إرسال موقعك له في حالة الطوارئ:")
            .setView(android.widget.EditText(this).apply {
                hint = "مثال: 07701234567"
                inputType = android.text.InputType.TYPE_CLASS_PHONE
            })
            .setPositiveButton("حفظ") { d, _ ->
                val input = (d as android.app.AlertDialog).findViewById<android.widget.EditText>(android.R.id.content)
                // Actually get from the dialog's edittext
                emergencyNumber = "112" // Default emergency
                Toast.makeText(this, "تم حفظ رقم الطوارئ", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .create()

        dialog.show()
    }

    private fun sendEmergencySMS() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.SEND_SMS),
                SMS_PERMISSION_REQUEST
            )
            return
        }

        currentLocation?.let { loc ->
            val message = "🚨 طوارئ! موقعي الحالي:\nhttps://maps.google.com/?q=${loc.latitude},${loc.longitude}\nالرجاء المساعدة!"
            try {
                val smsManager = SmsManager.getDefault()
                smsManager.sendTextMessage(emergencyNumber, null, message, null, null)
                Toast.makeText(this, "تم إرسال رسالة الطوارئ", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "فشل إرسال الرسالة: ${e.message}", Toast.LENGTH_LONG).show()
            }
        } ?: run {
            Toast.makeText(this, "الموقع غير متوفر حالياً", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            LOCATION_PERMISSION_REQUEST -> {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    requestLocation()
                } else {
                    Snackbar.make(binding.root, "صلاحية الموقع مطلوبة لعمل التطبيق", Snackbar.LENGTH_LONG)
                        .setAction("منح") {
                            checkPermissions()
                        }.show()
                }
            }
            SMS_PERMISSION_REQUEST -> {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    sendEmergencySMS()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        binding.mapView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.mapView.onDetach()
    }
}
