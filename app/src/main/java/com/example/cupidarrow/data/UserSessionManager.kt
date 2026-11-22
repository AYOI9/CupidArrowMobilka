package com.example.cupidarrow.data

import android.content.Context
import android.content.SharedPreferences
import com.example.cupidarrow.CupidArrowApplication
import com.example.cupidarrow.model.Gender
import com.example.cupidarrow.model.LookingForOption
import com.example.cupidarrow.model.UserProfile
import org.json.JSONArray
import org.json.JSONObject

object UserSessionManager {
    private const val PREF_NAME = "cupid_arrow_session"
    private const val KEY_IS_LOGGED_IN = "key_is_logged_in"
    private const val KEY_UID = "key_uid"
    private const val KEY_PHONE = "key_phone"
    private const val KEY_NAME = "key_name"
    private const val KEY_EMAIL = "key_email"
    private const val KEY_AGE = "key_age"
    private const val KEY_GENDER = "key_gender"
    private const val KEY_LOOKING_FOR = "key_looking_for"
    private const val KEY_INTERESTS = "key_interests"
    private const val KEY_PHOTOS = "key_photos"
    private const val KEY_IS_LOCATION_ENABLED = "key_is_location_enabled"
    private const val KEY_IS_ONBOARDING_COMPLETED = "key_is_onboarding_completed"
    private const val KEY_REGISTERED_USERS_JSON = "key_registered_users_json"

    private val prefs: SharedPreferences by lazy {
        CupidArrowApplication.instance.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    fun isLoggedIn(): Boolean = prefs.getBoolean(KEY_IS_LOGGED_IN, false)

    fun getCurrentUser(): UserProfile? {
        if (!isLoggedIn()) return null
        val uid = prefs.getString(KEY_UID, "").orEmpty()
        val email = prefs.getString(KEY_EMAIL, "").orEmpty()
        if (uid.isEmpty() && email.isEmpty()) return null

        val genderName = prefs.getString(KEY_GENDER, "").orEmpty()
        val lookingForName = prefs.getString(KEY_LOOKING_FOR, "").orEmpty()
        val photosJson = prefs.getString(KEY_PHOTOS, "[]").orEmpty()
        val photosList = runCatching {
            val arr = JSONArray(photosJson)
            List(arr.length()) { idx -> arr.getString(idx) }
        }.getOrDefault(emptyList())

        return UserProfile(
            uid = uid,
            phone = prefs.getString(KEY_PHONE, "").orEmpty(),
            name = prefs.getString(KEY_NAME, "").orEmpty(),
            email = email,
            age = prefs.getInt(KEY_AGE, 23),
            gender = genderName.takeIf { it.isNotEmpty() }?.let {
                runCatching { Gender.valueOf(it) }.getOrNull()
            },
            lookingFor = lookingForName.takeIf { it.isNotEmpty() }?.let {
                runCatching { LookingForOption.valueOf(it) }.getOrNull()
            },
            interests = prefs.getStringSet(KEY_INTERESTS, emptySet()).orEmpty().toSet(),
            photos = photosList,
            isLocationEnabled = prefs.getBoolean(KEY_IS_LOCATION_ENABLED, false),
            isOnboardingCompleted = prefs.getBoolean(KEY_IS_ONBOARDING_COMPLETED, false)
        )
    }

    fun saveSession(profile: UserProfile) {
        prefs.edit()
            .putBoolean(KEY_IS_LOGGED_IN, true)
            .putString(KEY_UID, profile.uid)
            .putString(KEY_PHONE, profile.phone)
            .putString(KEY_NAME, profile.name)
            .putString(KEY_EMAIL, profile.email)
            .putInt(KEY_AGE, profile.age)
            .putString(KEY_GENDER, profile.gender?.name ?: "")
            .putString(KEY_LOOKING_FOR, profile.lookingFor?.name ?: "")
            .putStringSet(KEY_INTERESTS, profile.interests.toSet())
            .putString(KEY_PHOTOS, JSONArray(profile.photos).toString())
            .putBoolean(KEY_IS_LOCATION_ENABLED, profile.isLocationEnabled)
            .putBoolean(KEY_IS_ONBOARDING_COMPLETED, profile.isOnboardingCompleted)
            .apply()
    }

    fun saveRegisteredUser(email: String, password: String, profile: UserProfile) {
        val key = email.trim().lowercase()
        if (key.isEmpty()) return
        runCatching {
            val root = JSONObject(prefs.getString(KEY_REGISTERED_USERS_JSON, "{}") ?: "{}")
            val userObj = profileToJson(profile).apply {
                put("password", password)
            }
            root.put(key, userObj)
            prefs.edit().putString(KEY_REGISTERED_USERS_JSON, root.toString()).apply()
        }
    }

    fun updateRegisteredUserProfile(profile: UserProfile) {
        val key = profile.email.trim().lowercase()
        if (key.isEmpty()) return
        runCatching {
            val root = JSONObject(prefs.getString(KEY_REGISTERED_USERS_JSON, "{}") ?: "{}")
            val existingPassword = if (root.has(key)) {
                root.getJSONObject(key).optString("password", "")
            } else {
                ""
            }
            val userObj = profileToJson(profile).apply {
                put("password", existingPassword)
            }
            root.put(key, userObj)
            prefs.edit().putString(KEY_REGISTERED_USERS_JSON, root.toString()).apply()
        }
    }

    fun getRegisteredUser(email: String): Pair<String, UserProfile>? {
        val key = email.trim().lowercase()
        if (key.isEmpty()) return null
        return runCatching {
            val root = JSONObject(prefs.getString(KEY_REGISTERED_USERS_JSON, "{}") ?: "{}")
            if (!root.has(key)) return null
            val obj = root.getJSONObject(key)
            val password = obj.optString("password", "")
            val interestsArr = obj.optJSONArray("interests")
            val interests = buildSet {
                if (interestsArr != null) {
                    for (i in 0 until interestsArr.length()) {
                        add(interestsArr.getString(i))
                    }
                }
            }
            val photosArr = obj.optJSONArray("photos")
            val photos = buildList {
                if (photosArr != null) {
                    for (i in 0 until photosArr.length()) {
                        add(photosArr.getString(i))
                    }
                }
            }
            val genderName = obj.optString("gender", "")
            val lookingForName = obj.optString("lookingFor", "")
            val profile = UserProfile(
                uid = obj.optString("uid", ""),
                phone = obj.optString("phone", ""),
                name = obj.optString("name", ""),
                email = obj.optString("email", ""),
                age = obj.optInt("age", 23),
                gender = genderName.takeIf { it.isNotEmpty() }?.let {
                    runCatching { Gender.valueOf(it) }.getOrNull()
                },
                lookingFor = lookingForName.takeIf { it.isNotEmpty() }?.let {
                    runCatching { LookingForOption.valueOf(it) }.getOrNull()
                },
                interests = interests,
                photos = photos,
                isLocationEnabled = obj.optBoolean("isLocationEnabled", false),
                isOnboardingCompleted = obj.optBoolean("isOnboardingCompleted", false)
            )
            password to profile
        }.getOrNull()
    }

    fun clearSession() {
        prefs.edit()
            .putBoolean(KEY_IS_LOGGED_IN, false)
            .apply()
    }

    private fun profileToJson(profile: UserProfile): JSONObject {
        return JSONObject().apply {
            put("uid", profile.uid)
            put("phone", profile.phone)
            put("name", profile.name)
            put("email", profile.email)
            put("age", profile.age)
            put("gender", profile.gender?.name ?: "")
            put("lookingFor", profile.lookingFor?.name ?: "")
            put("interests", JSONArray(profile.interests.toList()))
            put("photos", JSONArray(profile.photos))
            put("isLocationEnabled", profile.isLocationEnabled)
            put("isOnboardingCompleted", profile.isOnboardingCompleted)
        }
    }
}
