package com.narspoof

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var fromSpinner: Spinner
    private lateinit var toSpinner: Spinner
    private lateinit var speedInput: EditText
    private lateinit var toggleButton: Button
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        fromSpinner = findViewById(R.id.from)
        toSpinner = findViewById(R.id.to)
        speedInput = findViewById(R.id.speed)
        toggleButton = findViewById(R.id.toggle)
        statusText = findViewById(R.id.status)

        showPlaces(fromIndex = 0, toIndex = 1)

        toggleButton.setOnClickListener {
            if (SpoofService.running) SpoofService.stop(this) else startTrip()
        }
        findViewById<Button>(R.id.add_place).setOnClickListener { addPlace() }
        findViewById<Button>(R.id.remove_place).setOnClickListener { removePlace() }
        findViewById<Button>(R.id.api_key).setOnClickListener { editApiKey() }
        findViewById<Button>(R.id.dev_options).setOnClickListener { openDeveloperOptions() }
    }

    override fun onStart() {
        super.onStart()
        SpoofService.listener = ::render
        render()
    }

    override fun onStop() {
        SpoofService.listener = null
        super.onStop()
    }

    private fun render() {
        val running = SpoofService.running
        statusText.text = SpoofService.status
        toggleButton.setText(if (running) R.string.stop else R.string.start)
        fromSpinner.isEnabled = !running
        toSpinner.isEnabled = !running
        speedInput.isEnabled = !running
    }

    private fun showPlaces(fromIndex: Int, toIndex: Int) {
        val places = prefs.places
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, places)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        fromSpinner.adapter = adapter
        toSpinner.adapter = adapter
        if (places.isNotEmpty()) {
            fromSpinner.setSelection(fromIndex.coerceIn(0, places.lastIndex))
            toSpinner.setSelection(toIndex.coerceIn(0, places.lastIndex))
        }
    }

    private fun startTrip() {
        val from = fromSpinner.selectedItem as? Place
        val to = toSpinner.selectedItem as? Place
        val speedText = normalizeDigits(speedInput.text.toString()).trim()
        val speedKmh = speedText.toDoubleOrNull()
        when {
            from == null || to == null -> toast("Add some places first.")
            from.location == to.location -> toast("Pick two different places.")
            speedText.isNotEmpty() && (speedKmh == null || speedKmh <= 0) ->
                toast("Enter a speed above 0, or leave it empty for Neshan's speeds.")
            !hasLocationPermission() -> requestPermissions(neededPermissions(), REQUEST_PERMISSIONS)
            else -> SpoofService.start(this, from, to, speedKmh)
        }
    }

    private fun addPlace() {
        val name = EditText(this).apply {
            hint = "Name"
            setSingleLine()
        }
        val location = EditText(this).apply {
            hint = "35.7, 51.4 or a Google Maps link"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Add place")
            .setView(form(name, location))
            .setPositiveButton("Add", null)
            .setNegativeButton("Cancel", null)
            .show()
        // Set here so the dialog stays open when the input is wrong.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val placeName = name.text.toString().trim()
            val latLng = parseLocation(location.text.toString())
            when {
                placeName.isEmpty() -> name.error = "Enter a name"
                latLng == null -> location.error = "No coordinates found. Paste \"lat, lng\" or a full map link."
                else -> {
                    val places = prefs.places + Place(placeName, latLng)
                    prefs.places = places
                    showPlaces(fromSpinner.selectedItemPosition, places.lastIndex)
                    dialog.dismiss()
                }
            }
        }
    }

    private fun removePlace() {
        val places = prefs.places
        if (places.isEmpty()) return toast("There are no places.")
        AlertDialog.Builder(this)
            .setTitle("Remove which place?")
            .setItems(places.map { it.name }.toTypedArray()) { _, which ->
                prefs.places = places.filterIndexed { i, _ -> i != which }
                showPlaces(fromSpinner.selectedItemPosition, toSpinner.selectedItemPosition)
                toast("Removed ${places[which].name}.")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun editApiKey() {
        val input = EditText(this).apply {
            setText(prefs.customApiKey)
            hint = "service.…"
            setSingleLine()
        }
        val builtIn = if (BuildConfig.NESHAN_API_KEY.isBlank()) "This build has no key of its own."
        else "Leave empty to use the key this build came with."
        AlertDialog.Builder(this)
            .setTitle("Neshan API key")
            .setMessage("A service key with the routing service enabled. $builtIn")
            .setView(form(input))
            .setPositiveButton("Save") { _, _ ->
                prefs.customApiKey = input.text.toString()
                toast("Saved. Used from the next trip.")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun form(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val padding = (20 * resources.displayMetrics.density).toInt()
        setPadding(padding, padding / 2, padding, 0)
        views.forEach { addView(it) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSIONS) return
        if (hasLocationPermission()) startTrip() else toast("Location permission is needed to run in the background.")
    }

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun neededPermissions() = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    private fun openDeveloperOptions() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            toast("Enable Developer options first: tap Build number 7 times in About phone.")
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private companion object {
        const val REQUEST_PERMISSIONS = 1
    }
}
