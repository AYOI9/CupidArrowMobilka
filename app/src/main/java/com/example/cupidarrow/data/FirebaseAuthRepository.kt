package com.example.cupidarrow.data

import com.example.cupidarrow.model.Gender
import com.example.cupidarrow.model.LookingForOption
import com.example.cupidarrow.model.UserProfile
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

class FirebaseAuthRepository(
    private val auth: FirebaseAuth = FirebaseModule.auth,
    private val firestore: FirebaseFirestore = FirebaseModule.firestore
) {
    val currentUser: FirebaseUser?
        get() = auth.currentUser

    fun isLoggedIn(): Boolean = auth.currentUser != null || UserSessionManager.isLoggedIn()

    fun getSavedProfile(): UserProfile? = UserSessionManager.getCurrentUser()

    suspend fun registerWithEmail(email: String, password: String): Result<UserProfile> {
        val trimmedEmail = email.trim()
        try {
            val result = withTimeoutOrNull(3500L) {
                auth.createUserWithEmailAndPassword(trimmedEmail, password).await()
            }
            val firebaseUser = result?.user
            if (firebaseUser != null) {
                val profile = UserProfile(
                    uid = firebaseUser.uid,
                    email = trimmedEmail,
                    isOnboardingCompleted = false
                )
                UserSessionManager.saveRegisteredUser(trimmedEmail, password, profile)
                UserSessionManager.saveSession(profile)
                runCatching {
                    withTimeoutOrNull(2500L) {
                        firestore.collection(USERS_COLLECTION)
                            .document(firebaseUser.uid)
                            .set(
                                profile.toFirestoreMap() + mapOf("updatedAt" to FieldValue.serverTimestamp()),
                                SetOptions.merge()
                            )
                            .await()
                    }
                }
                return Result.success(profile)
            }
        } catch (e: Exception) {
            if (!isFallbackTrigger(e)) {
                return Result.failure(Exception(mapFirebaseError(e), e))
            }
        }

        // Офлайн-демо / заглушка google-services.json: регистрируем локально через UserSessionManager
        val existing = UserSessionManager.getRegisteredUser(trimmedEmail)
        if (existing != null) {
            return Result.failure(Exception("Пользователь с таким email уже зарегистрирован"))
        }
        val localProfile = UserProfile(
            uid = UUID.randomUUID().toString(),
            email = trimmedEmail,
            isOnboardingCompleted = false
        )
        UserSessionManager.saveRegisteredUser(trimmedEmail, password, localProfile)
        UserSessionManager.saveSession(localProfile)
        return Result.success(localProfile)
    }

    suspend fun loginWithEmail(email: String, password: String): Result<UserProfile> {
        val trimmedEmail = email.trim()
        try {
            val result = withTimeoutOrNull(3500L) {
                auth.signInWithEmailAndPassword(trimmedEmail, password).await()
            }
            val firebaseUser = result?.user
            if (firebaseUser != null) {
                val remoteProfile = loadUserProfile(firebaseUser.uid).getOrNull()
                val localCached = UserSessionManager.getRegisteredUser(trimmedEmail)?.second
                val mergedProfile = mergeProfiles(
                    uid = firebaseUser.uid,
                    email = trimmedEmail,
                    remote = remoteProfile,
                    local = localCached
                )
                UserSessionManager.saveRegisteredUser(trimmedEmail, password, mergedProfile)
                UserSessionManager.saveSession(mergedProfile)
                return Result.success(mergedProfile)
            }
        } catch (e: Exception) {
            if (!isFallbackTrigger(e)) {
                return Result.failure(Exception(mapFirebaseError(e), e))
            }
        }

        // Фолбэк на локальный кеш аккаунтов при таймауте/отсутствии сети/заглушке
        val localEntry = UserSessionManager.getRegisteredUser(trimmedEmail)
            ?: return Result.failure(Exception("Аккаунт с таким email не найден. Сначала зарегистрируйся"))

        if (localEntry.first != password) {
            return Result.failure(Exception("Неверный email или пароль"))
        }

        val profile = localEntry.second
        UserSessionManager.saveSession(profile)
        return Result.success(profile)
    }

    suspend fun saveUserProfile(uid: String, profile: UserProfile): Result<Unit> {
        val updated = profile.copy(uid = uid)
        UserSessionManager.saveSession(updated)
        UserSessionManager.updateRegisteredUserProfile(updated)

        return try {
            val payload = updated.toFirestoreMap() + mapOf(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            withTimeoutOrNull(3000L) {
                firestore.collection(USERS_COLLECTION)
                    .document(uid)
                    .set(payload, SetOptions.merge())
                    .await()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            if (isFallbackTrigger(e)) {
                Result.success(Unit)
            } else {
                Result.failure(Exception(mapFirebaseError(e), e))
            }
        }
    }

    suspend fun loadUserProfile(uid: String): Result<UserProfile?> {
        return try {
            val snapshot = withTimeoutOrNull(2500L) {
                firestore.collection(USERS_COLLECTION)
                    .document(uid)
                    .get()
                    .await()
            } ?: return Result.success(null)

            if (!snapshot.exists()) {
                return Result.success(null)
            }

            val genderStr = snapshot.getString("gender").orEmpty()
            val lookingForStr = snapshot.getString("lookingFor").orEmpty()
            val interestsList = (snapshot.get("interests") as? List<*>)
                ?.mapNotNull { it as? String }
                ?.toSet()
                .orEmpty()
            val photosList = (snapshot.get("photos") as? List<*>)
                ?.mapNotNull { it as? String }
                .orEmpty()

            val profile = UserProfile(
                uid = snapshot.getString("uid").orEmpty().ifEmpty { uid },
                phone = snapshot.getString("phone").orEmpty(),
                name = snapshot.getString("name").orEmpty(),
                email = snapshot.getString("email").orEmpty(),
                age = snapshot.getLong("age")?.toInt() ?: 23,
                gender = genderStr.takeIf { it.isNotEmpty() }?.let {
                    runCatching { Gender.valueOf(it) }.getOrNull()
                },
                lookingFor = lookingForStr.takeIf { it.isNotEmpty() }?.let {
                    runCatching { LookingForOption.valueOf(it) }.getOrNull()
                },
                interests = interestsList,
                photos = photosList,
                isLocationEnabled = snapshot.getBoolean("isLocationEnabled") ?: false,
                isOnboardingCompleted = snapshot.getBoolean("isOnboardingCompleted") ?: false
            )
            Result.success(profile)
        } catch (e: Exception) {
            Result.failure(Exception(mapFirebaseError(e), e))
        }
    }

    fun signOut() {
        runCatching { auth.signOut() }
        UserSessionManager.clearSession()
    }

    private fun mergeProfiles(
        uid: String,
        email: String,
        remote: UserProfile?,
        local: UserProfile?
    ): UserProfile {
        if (remote == null && local == null) {
            return UserProfile(uid = uid, email = email)
        }
        val base = remote ?: local!!
        return base.copy(
            uid = uid,
            email = base.email.ifEmpty { email },
            phone = base.phone.ifEmpty { local?.phone.orEmpty() },
            name = base.name.ifEmpty { local?.name.orEmpty() },
            gender = base.gender ?: local?.gender,
            lookingFor = base.lookingFor ?: local?.lookingFor,
            interests = base.interests.ifEmpty { local?.interests.orEmpty() },
            photos = base.photos.ifEmpty { local?.photos.orEmpty() },
            isLocationEnabled = base.isLocationEnabled || (local?.isLocationEnabled == true),
            isOnboardingCompleted = base.isOnboardingCompleted || (local?.isOnboardingCompleted == true)
        )
    }

    private fun isFallbackTrigger(e: Exception): Boolean {
        if (e is FirebaseNetworkException) return true
        val raw = e.message.orEmpty()
        return raw.contains("API key not valid", ignoreCase = true) ||
            raw.contains("CONFIGURATION_NOT_FOUND", ignoreCase = true) ||
            raw.contains("network error", ignoreCase = true)
    }

    private fun mapFirebaseError(e: Exception): String {
        val raw = e.message.orEmpty()
        if (raw.contains("API key not valid", ignoreCase = true) ||
            raw.contains("CONFIGURATION_NOT_FOUND", ignoreCase = true)
        ) {
            return "Замени временную заглушку app/google-services.json на реальный файл из Firebase Console"
        }

        if (e is FirebaseNetworkException) {
            return "Нет подключения к интернету. Проверь сеть и повтори попытку"
        }

        if (e is FirebaseAuthException) {
            return when (e.errorCode) {
                "ERROR_EMAIL_ALREADY_IN_USE" -> "Пользователь с таким email уже зарегистрирован"
                "ERROR_INVALID_EMAIL" -> "Некорректный формат электронной почты"
                "ERROR_WEAK_PASSWORD" -> "Слишком слабый пароль (минимум 6 символов)"
                "ERROR_WRONG_PASSWORD" -> "Неверный пароль"
                "ERROR_USER_NOT_FOUND" -> "Аккаунт с таким email не найден"
                "ERROR_INVALID_CREDENTIAL" -> "Неверный email или пароль"
                "ERROR_USER_DISABLED" -> "Учетная запись заблокирована"
                "ERROR_TOO_MANY_REQUESTS" -> "Слишком много попыток входа. Попробуй позже"
                else -> "Ошибка авторизации Firebase: ${e.localizedMessage ?: e.errorCode}"
            }
        }

        return e.localizedMessage ?: "Неизвестная ошибка Firebase"
    }

    companion object {
        private const val USERS_COLLECTION = "users"
    }
}
