package com.project.safety

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import com.project.safety.databinding.ActivityIncidentReportBinding
import com.project.safety.utils.Constants
import com.project.safety.utils.SharedPrefManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class IncidentReportActivity : AppCompatActivity() {

    private lateinit var binding: ActivityIncidentReportBinding
    private lateinit var sharedPref: SharedPrefManager
    private lateinit var db: FirebaseFirestore
    private lateinit var storage: FirebaseStorage

    private var selectedImageUri: Uri? = null
    private var selectedAudioUri: Uri? = null
    private var selectedVideoUri: Uri? = null
    private var currentPhotoUri: Uri? = null

    private val CAMERA_REQUEST = 1001
    private val GALLERY_REQUEST = 1002
    private val AUDIO_REQUEST = 1003
    private val VIDEO_REQUEST = 1004

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityIncidentReportBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sharedPref = SharedPrefManager.getInstance(this)
        db = FirebaseFirestore.getInstance()
        storage = FirebaseStorage.getInstance()

        setupSpinner()
        setupClickListeners()
    }

    private fun setupSpinner() {
        val incidentTypes = resources.getStringArray(R.array.incident_types)
        val adapter = android.widget.ArrayAdapter(
            this,
            R.layout.spinner_item,
            incidentTypes
        )
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        binding.spIncidentType.adapter = adapter
    }

    private fun setupClickListeners() {
        binding.btnTakePhoto.setOnClickListener {
            openCamera()
        }

        binding.btnSelectPhoto.setOnClickListener {
            openGallery()
        }

        binding.btnRecordAudio.setOnClickListener {
            recordAudio()
        }

        binding.btnRecordVideo.setOnClickListener {
            recordVideo()
        }

        binding.btnSubmitReport.setOnClickListener {
            submitIncidentReport()
        }

        binding.swAnonymous.setOnCheckedChangeListener { _, isChecked ->
            binding.layoutPersonalInfo.visibility = if (isChecked) android.view.View.GONE else android.view.View.VISIBLE
        }
    }

    private fun openCamera() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                CAMERA_REQUEST
            )
        } else {
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            val photoFile = createImageFile()
            val photoURI = FileProvider.getUriForFile(
                this,
                "${packageName}.provider",
                photoFile
            )
            currentPhotoUri = photoURI
            intent.putExtra(MediaStore.EXTRA_OUTPUT, photoURI)
            startActivityForResult(intent, CAMERA_REQUEST)
        }
    }

    private fun openGallery() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, GALLERY_REQUEST)
    }

    private fun recordAudio() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                AUDIO_REQUEST
            )
        } else {
            val intent = Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION)
            startActivityForResult(intent, AUDIO_REQUEST)
        }
    }

    private fun recordVideo() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                VIDEO_REQUEST
            )
        } else {
            val intent = Intent(MediaStore.ACTION_VIDEO_CAPTURE)
            intent.putExtra(MediaStore.EXTRA_DURATION_LIMIT, 60) // 1 minute max
            startActivityForResult(intent, VIDEO_REQUEST)
        }
    }

    private fun createImageFile(): File {
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val storageDir = getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES)
        return File.createTempFile(
            "JPEG_${timeStamp}_",
            ".jpg",
            storageDir
        )
    }

    private fun submitIncidentReport() {
        val incidentType = binding.spIncidentType.selectedItem.toString()
        val location = binding.etLocation.text.toString().trim()
        val description = binding.etDescription.text.toString().trim()
        val isAnonymous = binding.swAnonymous.isChecked

        if (location.isEmpty() || description.isEmpty()) {
            Toast.makeText(this, "Please fill location and description", Toast.LENGTH_SHORT).show()
            return
        }

        // Check SMS permission
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.SEND_SMS), 201)
            return
        }

        binding.progressBar.visibility = android.view.View.VISIBLE
        binding.btnSubmitReport.isEnabled = false

        // Get current location
        val lastLocation = sharedPref.getLastKnownLocation()
        val latitude = lastLocation?.split(",")?.get(0)?.toDoubleOrNull()
        val longitude = lastLocation?.split(",")?.get(1)?.toDoubleOrNull()
        val locationLink = if (latitude != null && longitude != null) {
            "https://maps.google.com/?q=$latitude,$longitude"
        } else null

        val incidentData = hashMapOf<String, Any>(
            "type" to incidentType,
            "location" to location,
            "description" to description,
            "latitude" to (latitude ?: ""),
            "longitude" to (longitude ?: ""),
            "anonymous" to isAnonymous,
            "timestamp" to System.currentTimeMillis(),
            "status" to "reported"
        )

        // Add reporter info if not anonymous
        var reporterName = "Anonymous"
        var reporterPhone = ""
        if (!isAnonymous) {
            reporterName = binding.etReporterName.text.toString().trim()
            reporterPhone = binding.etReporterPhone.text.toString().trim()

            incidentData["reporterName"] = reporterName
            incidentData["reporterPhone"] = reporterPhone
        }

        // Save to Firestore (if available)
        saveIncidentToFirestore(incidentData)

        // Send SMS to PRIMARY emergency contact only
        sendReportToPrimaryContact(incidentType, location, description, reporterName, reporterPhone, locationLink)
    }

    private fun sendReportToPrimaryContact(incidentType: String, location: String, description: String, reporterName: String, reporterPhone: String, locationLink: String?) {
        val contacts = sharedPref.getEmergencyContacts()

        if (contacts.isEmpty()) {
            binding.progressBar.visibility = android.view.View.GONE
            binding.btnSubmitReport.isEnabled = true
            Toast.makeText(this, "No emergency contacts found.", Toast.LENGTH_SHORT).show()
            return
        }

        // Find primary contact or use first contact
        val primaryContact = contacts.firstOrNull { it.isPrimary } ?: contacts[0]

        // Create comprehensive incident report message
        val timestamp = System.currentTimeMillis()
        val dateFormat = SimpleDateFormat("MMM dd, yyyy hh:mm a", Locale.getDefault())
        val formattedTime = dateFormat.format(Date(timestamp))

        val message = buildString {
            append("🚨 INCIDENT REPORT 🚨\n\n")
            append("📋 Type: $incidentType\n\n")
            append("📍 Location: $location\n")
            if (locationLink != null) {
                append("Google Maps: $locationLink\n")
            }
            append("\n📝 Description:\n$description\n\n")
            append("👤 Reporter: $reporterName\n")
            if (reporterPhone.isNotEmpty()) {
                append("📞 Phone: $reporterPhone\n")
            }
            append("\n🕐 Time: $formattedTime\n\n")
            
            // Add evidence info
            val evidenceCount = listOfNotNull(selectedImageUri, selectedAudioUri, selectedVideoUri).size
            if (evidenceCount > 0) {
                append("📎 Evidence: $evidenceCount file(s) attached\n")
            }
            
            append("\nSent from Women Safety App")
        }

        // Send via SMS
        try {
            val smsManager = android.telephony.SmsManager.getDefault()
            val parts = smsManager.divideMessage(message)
            smsManager.sendMultipartTextMessage(
                primaryContact.number,
                null,
                parts,
                null,
                null
            )

            binding.progressBar.visibility = android.view.View.GONE
            binding.btnSubmitReport.isEnabled = true

            Toast.makeText(
                this,
                "✅ Incident report sent to ${primaryContact.name}\n📧 Check SMS for details",
                Toast.LENGTH_LONG
            ).show()

            // Offer to share evidence files if available
            if (selectedImageUri != null || selectedAudioUri != null || selectedVideoUri != null) {
                shareEvidenceFiles()
            } else {
                finish()
            }
        } catch (e: Exception) {
            binding.progressBar.visibility = android.view.View.GONE
            binding.btnSubmitReport.isEnabled = true
            Toast.makeText(this, "Failed to send report: ${e.message}", Toast.LENGTH_LONG).show()
            e.printStackTrace()
        }
    }

    private fun shareEvidenceFiles() {
        try {
            val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                val uris = ArrayList<Uri>()
                selectedImageUri?.let { uris.add(it) }
                selectedAudioUri?.let { uris.add(it) }
                selectedVideoUri?.let { uris.add(it) }
                
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                putExtra(Intent.EXTRA_SUBJECT, "🚨 Incident Evidence Files")
                putExtra(Intent.EXTRA_TEXT, "Evidence files from incident report")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            startActivity(Intent.createChooser(shareIntent, "Share evidence with primary contact"))
            finish()
        } catch (e: Exception) {
            android.util.Log.e("IncidentReport", "Failed to share evidence", e)
            Toast.makeText(this, "Evidence files saved locally", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun saveIncidentToFirestore(incidentData: HashMap<String, Any>) {
        // Save to Firestore for record keeping (optional)
        try {
            db.collection(Constants.COLLECTION_INCIDENTS)
                .add(incidentData)
                .addOnSuccessListener {
                    android.util.Log.d("IncidentReport", "Incident saved to Firestore")
                }
                .addOnFailureListener { e ->
                    android.util.Log.e("IncidentReport", "Failed to save to Firestore: ${e.message}")
                    // Don't show error to user, continue with SMS sending
                }
        } catch (e: Exception) {
            android.util.Log.e("IncidentReport", "Firestore exception: ${e.message}")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (resultCode == RESULT_OK) {
            when (requestCode) {
                CAMERA_REQUEST -> {
                    currentPhotoUri?.let { uri ->
                        selectedImageUri = uri
                        binding.ivPreview.setImageURI(uri)
                    }
                }
                GALLERY_REQUEST -> {
                    data?.data?.let { uri ->
                        selectedImageUri = uri
                        binding.ivPreview.setImageURI(uri)
                    }
                }
                AUDIO_REQUEST -> {
                    data?.data?.let { uri ->
                        selectedAudioUri = uri
                        binding.tvAudioStatus.text = "Audio recorded ✓"
                    }
                }
                VIDEO_REQUEST -> {
                    data?.data?.let { uri ->
                        selectedVideoUri = uri
                        binding.tvVideoStatus.text = "Video recorded ✓"
                    }
                }
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            when (requestCode) {
                CAMERA_REQUEST -> openCamera()
                AUDIO_REQUEST -> recordAudio()
                VIDEO_REQUEST -> recordVideo()
            }
        }
    }
}
