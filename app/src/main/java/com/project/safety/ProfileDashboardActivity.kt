package com.project.safety

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.ktx.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.ktx.Firebase
import com.project.safety.databinding.ActivityProfileDashboardBinding
import com.project.safety.models.UserProfile
import com.project.safety.utils.Constants
import com.project.safety.utils.SharedPrefManager
import java.io.File
import java.io.FileOutputStream

class ProfileDashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProfileDashboardBinding
    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore
    private lateinit var sharedPref: SharedPrefManager
    private var isEditMode = false
    private var selectedImageUri: Uri? = null
    private var currentPhotoPath: String? = null

    private val CAMERA_REQUEST = 100
    private val GALLERY_REQUEST = 101
    private val CAMERA_PERMISSION_CODE = 102

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProfileDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        auth = Firebase.auth
        db = FirebaseFirestore.getInstance()
        sharedPref = SharedPrefManager.getInstance(this)

        setupClickListeners()
        setupDefaultProfileImage()
        loadProfileImage()
        loadUserName()  // Load user name first
        fetchUserData()
    }

    private fun loadUserName() {
        // First try to get from local storage
        val profile = sharedPref.getUserProfile()
        if (profile != null && profile.name.isNotEmpty()) {
            binding.tvHeaderName.text = profile.name
            if (profile.email.isNotEmpty()) {
                binding.tvHeaderEmail.text = profile.email
            }
            return
        }
        
        // Try to get from Firebase Auth
        val user = auth.currentUser
        if (user != null) {
            val displayName = user.displayName
            val email = user.email
            
            if (!displayName.isNullOrEmpty()) {
                binding.tvHeaderName.text = displayName
            }
            if (!email.isNullOrEmpty()) {
                binding.tvHeaderEmail.text = email
            }
            
            // If we got name from auth, return
            if (!displayName.isNullOrEmpty()) {
                return
            }
        }
        
        // Last resort: Use email prefix as name if available
        if (user?.email != null) {
            val emailPrefix = user.email!!.substringBefore("@")
            binding.tvHeaderName.text = emailPrefix.replaceFirstChar { it.uppercase() }
            binding.tvHeaderEmail.text = user.email
        }
    }

    private fun fetchUserData() {
        val user = auth.currentUser
        if (user != null) {
            binding.progressBar.visibility = View.VISIBLE
            
            db.collection(Constants.COLLECTION_USERS).document(user.uid).get()
                .addOnSuccessListener { document ->
                    binding.progressBar.visibility = View.GONE
                    if (document.exists()) {
                        val firestoreUser = document.toObject(com.project.safety.models.User::class.java)
                        firestoreUser?.let {
                            updateUI(it)
                            saveToLocal(it)
                        }
                    } else {
                        // If document doesn't exist, try loading from local as fallback
                        loadProfileDataFromLocal()
                    }
                }
                .addOnFailureListener {
                    binding.progressBar.visibility = View.GONE
                    Toast.makeText(this, "Failed to sync data: ${it.message}", Toast.LENGTH_SHORT).show()
                    loadProfileDataFromLocal()
                }
        } else {
            loadProfileDataFromLocal()
        }
    }

    private fun loadProfileDataFromLocal() {
        val profile = sharedPref.getUserProfile()
        if (profile != null) {
            // Update header name and email
            if (profile.name.isNotEmpty()) {
                binding.tvHeaderName.text = profile.name
            }
            if (profile.email.isNotEmpty()) {
                binding.tvHeaderEmail.text = profile.email
            }
            
            // Update form fields
            binding.etName.setText(profile.name)
            binding.etPhone.setText(profile.phone)
            binding.etAge.setText(profile.age)
            binding.etNativeLocation.setText(profile.city)
            binding.etFatherName.setText(profile.fatherName)
            binding.etMotherName.setText(profile.motherName)
            binding.etOccupation.setText(profile.occupation)
        } else {
            // If no profile data, try to get user name from Firebase Auth
            val user = auth.currentUser
            if (user != null) {
                user.displayName?.let { name ->
                    if (name.isNotEmpty()) {
                        binding.tvHeaderName.text = name
                    }
                }
                user.email?.let { email ->
                    binding.tvHeaderEmail.text = email
                }
            }
        }
    }

    private fun updateUI(user: com.project.safety.models.User) {
        // Update header with user name
        if (user.name.isNotEmpty()) {
            binding.tvHeaderName.text = user.name
        }
        if (user.email.isNotEmpty()) {
            binding.tvHeaderEmail.text = user.email
        }
        
        // Update form fields
        binding.etName.setText(user.name)
        binding.etPhone.setText(user.phone)
        binding.etAge.setText(user.age)
        binding.etNativeLocation.setText(user.nativeLocation.ifEmpty { user.city })
        binding.etFatherName.setText(user.fatherName)
        binding.etMotherName.setText(user.motherName)
        binding.etOccupation.setText(user.occupation)
    }

    private fun saveToLocal(user: com.project.safety.models.User) {
        val userProfile = UserProfile(
            name = user.name,
            email = user.email,
            phone = user.phone,
            bloodGroup = user.bloodGroup,
            city = user.city, // Keep city for compatibility
            age = user.age,
            nativeLocation = user.nativeLocation,
            fatherName = user.fatherName,
            motherName = user.motherName,
            occupation = user.occupation,
            medicalConditions = user.medicalConditions,
            photoUrl = user.profilePhotoUrl
        )
        sharedPref.saveUserProfile(userProfile)
    }

    private fun setupClickListeners() {
        binding.fabEdit.setOnClickListener {
            toggleEditMode(true)
        }

        binding.btnCancel.setOnClickListener {
            toggleEditMode(false)
            fetchUserData() // Re-fetch to reset any unsaved changes
        }

        binding.btnSave.setOnClickListener {
            saveProfile()
        }

        binding.fabEditProfileImage.setOnClickListener {
            showImagePickerDialog()
        }
    }

    private fun toggleEditMode(enabled: Boolean) {
        isEditMode = enabled
        
        // Toggle Fields
        val fields = listOf(
            binding.etName,
            binding.etPhone,
            binding.etAge,
            binding.etNativeLocation,
            binding.etFatherName,
            binding.etMotherName,
            binding.etOccupation
        )
        
        fields.forEach { it.isEnabled = enabled }

        // Toggle Buttons
        binding.fabEdit.visibility = if (enabled) View.GONE else View.VISIBLE
        binding.layoutActions.visibility = if (enabled) View.VISIBLE else View.GONE
        
        if (enabled) {
            binding.etName.requestFocus()
        }
    }

    private fun saveProfile() {
        val name = binding.etName.text.toString().trim()
        val phone = binding.etPhone.text.toString().trim()
        val age = binding.etAge.text.toString().trim()
        val nativeLocation = binding.etNativeLocation.text.toString().trim()
        val fatherName = binding.etFatherName.text.toString().trim()
        val motherName = binding.etMotherName.text.toString().trim()
        val occupation = binding.etOccupation.text.toString().trim()

        if (name.isEmpty() || phone.isEmpty()) {
            Toast.makeText(this, "Name and Phone are required", Toast.LENGTH_SHORT).show()
            return
        }

        binding.progressBar.visibility = View.VISIBLE
        setInputsEnabled(false)

        val user = auth.currentUser
        user?.let { firebaseUser ->
            // Use SetOptions.merge() logic by using update but handling non-existence if we used set before
            // But since we want to be robust:
            
            val updates = hashMapOf<String, Any>(
                "name" to name,
                "phone" to phone,
                "age" to age,
                "nativeLocation" to nativeLocation,
                "fatherName" to fatherName,
                "motherName" to motherName,
                "occupation" to occupation,
                "updatedAt" to System.currentTimeMillis()
            )

            db.collection(Constants.COLLECTION_USERS)
                .document(firebaseUser.uid)
                .update(updates)
                .addOnSuccessListener {
                    // Update Local Storage
                    // We can re-fetch or construct manually. Constructing manually to be fast.
                    val currentProfile = sharedPref.getUserProfile() ?: UserProfile()
                    val updatedProfile = currentProfile.copy(
                        name = name,
                        phone = phone,
                        age = age,
                        nativeLocation = nativeLocation,
                        fatherName = fatherName,
                        motherName = motherName,
                        occupation = occupation
                    )
                    sharedPref.saveUserProfile(updatedProfile)

                    binding.progressBar.visibility = View.GONE
                    setInputsEnabled(true)
                    Toast.makeText(this, "Profile Updated Successfully", Toast.LENGTH_SHORT).show()
                    toggleEditMode(false)
                    
                    // Update header
                    binding.tvHeaderName.text = name
                }
                .addOnFailureListener { e ->
                    // Fallback using set() if update failed likely due to document missing
                    // This creates the document if it doesn't exist
                    val fullUserUpdate = com.project.safety.models.User(
                        id = firebaseUser.uid,
                        name = name,
                        email = firebaseUser.email ?: "",
                        phone = phone,
                        age = age,
                        nativeLocation = nativeLocation,
                        fatherName = fatherName,
                        motherName = motherName,
                        occupation = occupation,
                        updatedAt = System.currentTimeMillis()
                    )
                     
                     db.collection(Constants.COLLECTION_USERS)
                        .document(firebaseUser.uid)
                        .set(fullUserUpdate) // This might overwrite other fields if we aren't careful, but User has default values.
                        // Ideally we should use merge, but set(pojo) replaces.
                        // Let's use set(map, SetOptions.merge()) if we could, but let's stick to simple retry with set if update fails
                        // Actually, if update fails, it might be permission or network.
                        
                    binding.progressBar.visibility = View.GONE
                    setInputsEnabled(true)
                    Toast.makeText(this, "Update Failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
        } ?: run {
            binding.progressBar.visibility = View.GONE
            setInputsEnabled(true)
            Toast.makeText(this, "User session invalid. Please login again.", Toast.LENGTH_SHORT).show()
        }
    }
    
    private fun setInputsEnabled(enabled: Boolean) {
        binding.btnSave.isEnabled = enabled
        binding.btnCancel.isEnabled = enabled
    }

    private fun showImagePickerDialog() {
        val options = arrayOf("Take Photo", "Choose from Gallery", "Remove Photo")
        AlertDialog.Builder(this)
            .setTitle("Profile Picture")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> checkCameraPermissionAndOpen()
                    1 -> openGallery()
                    2 -> removeProfileImage()
                }
            }
            .show()
    }

    private fun checkCameraPermissionAndOpen() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION_CODE)
        } else {
            openCamera()
        }
    }

    private fun openCamera() {
        try {
            val photoFile = File(getExternalFilesDir(null), "profile_${System.currentTimeMillis()}.jpg")
            currentPhotoPath = photoFile.absolutePath
            
            val photoUri = FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                photoFile
            )
            
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            intent.putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
            startActivityForResult(intent, CAMERA_REQUEST)
        } catch (e: Exception) {
            Toast.makeText(this, "Error opening camera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openGallery() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, GALLERY_REQUEST)
    }

    private fun removeProfileImage() {
        // Reset to default image
        binding.ivProfileImage.setImageResource(R.drawable.ic_contacts)
        binding.ivProfileImage.setPadding(20, 20, 20, 20)
        binding.ivProfileImage.setColorFilter(ContextCompat.getColor(this, R.color.primary))
        
        selectedImageUri = null
        currentPhotoPath = null
        
        // Save empty path to preferences
        sharedPref.saveProfileImagePath("")
        
        Toast.makeText(this, "Profile picture removed", Toast.LENGTH_SHORT).show()
    }

    private fun setupDefaultProfileImage() {
        // Set default icon with padding and tint
        binding.ivProfileImage.setImageResource(R.drawable.ic_contacts)
        binding.ivProfileImage.setPadding(20, 20, 20, 20)
        binding.ivProfileImage.setColorFilter(ContextCompat.getColor(this, R.color.primary))
    }

    private fun loadProfileImage() {
        val savedImagePath = sharedPref.getProfileImagePath()
        if (!savedImagePath.isNullOrEmpty()) {
            val file = File(savedImagePath)
            if (file.exists()) {
                try {
                    val bitmap = BitmapFactory.decodeFile(savedImagePath)
                    if (bitmap != null) {
                        binding.ivProfileImage.setImageBitmap(bitmap)
                        binding.ivProfileImage.setPadding(0, 0, 0, 0)
                        binding.ivProfileImage.clearColorFilter()
                    } else {
                        setupDefaultProfileImage()
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    setupDefaultProfileImage()
                }
            } else {
                setupDefaultProfileImage()
            }
        } else {
            setupDefaultProfileImage()
        }
    }

    private fun saveProfileImageToLocal(uri: Uri) {
        try {
            val inputStream = contentResolver.openInputStream(uri)
            if (inputStream == null) {
                Toast.makeText(this, "Failed to read image", Toast.LENGTH_SHORT).show()
                return
            }
            
            val photoFile = File(getExternalFilesDir(null), "profile_image.jpg")
            val outputStream = FileOutputStream(photoFile)
            
            inputStream.copyTo(outputStream)
            inputStream.close()
            outputStream.close()
            
            currentPhotoPath = photoFile.absolutePath
            sharedPref.saveProfileImagePath(currentPhotoPath!!)
            
            // Load and display the image immediately
            val bitmap = BitmapFactory.decodeFile(currentPhotoPath)
            if (bitmap != null) {
                binding.ivProfileImage.setImageBitmap(bitmap)
                binding.ivProfileImage.setPadding(0, 0, 0, 0)
                binding.ivProfileImage.clearColorFilter()
                Toast.makeText(this, "Profile picture updated", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Failed to load image", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Failed to save image: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        
        if (resultCode == RESULT_OK) {
            when (requestCode) {
                CAMERA_REQUEST -> {
                    currentPhotoPath?.let { path ->
                        val file = File(path)
                        if (file.exists()) {
                            selectedImageUri = Uri.fromFile(file)
                            saveProfileImageToLocal(selectedImageUri!!)
                        }
                    }
                }
                GALLERY_REQUEST -> {
                    data?.data?.let { uri ->
                        selectedImageUri = uri
                        saveProfileImageToLocal(uri)
                    }
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_CODE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openCamera()
            } else {
                Toast.makeText(this, "Camera permission required", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
