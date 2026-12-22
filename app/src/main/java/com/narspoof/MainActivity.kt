package com.narspoof

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var fromSpinner: Spinner
    private lateinit var toSpinner: Spinner
    private lateinit var speedInput: EditText
    private lateinit var toggleButton: Button
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        fromSpinner = findViewById(R.id.from)
        toSpinner = findViewById(R.id.to)
        speedInput = findViewById(R.id.speed)
        toggleButton = findViewById(R.id.toggle)
        statusText = findViewById(R.id.status)

        val places = ArrayAdapter(this, android.R.layout.simple_spinner_item, TEHRAN_PLACES)
        places.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        fromSpinner.adapter = places
        toSpinner.adapter = places
        toSpinner.setSelection(1)

        toggleButton.setOnClickListener {
            if (SpoofService.running) SpoofService.stop(this) else startTrip()
        }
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

    private fun startTrip() {
        val from = fromSpinner.selectedItem as Place
        val to = toSpinner.selectedItem as Place
        val speedKmh = speedInput.text.toString().toDoubleOrNull()
        when {
            from == to -> toast("Pick two different places.")
            speedKmh == null || speedKmh <= 0 -> toast("Enter a speed above 0.")
            !hasLocationPermission() -> requestPermissions(neededPermissions(), REQUEST_PERMISSIONS)
            else -> SpoofService.start(this, from, to, speedKmh)
        }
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
