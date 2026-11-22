package com.example.cupidarrow.viewmodel

import android.util.Patterns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cupidarrow.R
import com.example.cupidarrow.data.FirebaseAuthRepository
import com.example.cupidarrow.data.UserSessionManager
import com.example.cupidarrow.model.FeedCard
import com.example.cupidarrow.model.Gender
import com.example.cupidarrow.model.LookingForOption
import com.example.cupidarrow.model.UserProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthUiState(
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val isAuthenticated: Boolean = false,
    val isOnboardingCompleted: Boolean = false
)

class RegistrationViewModel : ViewModel() {

    private val authRepository = FirebaseAuthRepository()

    private val _userProfile = MutableStateFlow(UserProfile())
    val userProfile: StateFlow<UserProfile> = _userProfile.asStateFlow()

    private val _authState = MutableStateFlow(AuthUiState())
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val _feedProfiles = MutableStateFlow(sampleFeedProfiles())
    val feedProfiles: StateFlow<List<FeedCard>> = _feedProfiles.asStateFlow()

    init {
        val savedProfile = authRepository.getSavedProfile()
        val isLoggedIn = authRepository.isLoggedIn()
        val firebaseUser = authRepository.currentUser

        if (savedProfile != null) {
            _userProfile.value = savedProfile
        } else if (firebaseUser != null) {
            _userProfile.update {
                it.copy(
                    uid = firebaseUser.uid,
                    email = firebaseUser.email.orEmpty()
                )
            }
        }

        _authState.value = AuthUiState(
            isAuthenticated = isLoggedIn,
            isOnboardingCompleted = savedProfile?.isOnboardingCompleted == true
        )

        if (firebaseUser != null) {
            viewModelScope.launch {
                val remote = authRepository.loadUserProfile(firebaseUser.uid).getOrNull()
                if (remote != null) {
                    val currentLocal = _userProfile.value
                    val merged = remote.copy(
                        email = remote.email.ifEmpty { currentLocal.email },
                        isOnboardingCompleted = remote.isOnboardingCompleted || currentLocal.isOnboardingCompleted
                    )
                    _userProfile.value = merged
                    UserSessionManager.saveSession(merged)
                    _authState.update {
                        it.copy(
                            isAuthenticated = true,
                            isOnboardingCompleted = merged.isOnboardingCompleted
                        )
                    }
                }
            }
        }
    }

    fun clearAuthError() {
        _authState.update { it.copy(errorMessage = null) }
    }

    fun registerWithFirebase(
        email: String,
        password: String,
        confirmPassword: String,
        onSuccess: () -> Unit
    ) {
        val trimmedEmail = email.trim()
        if (!Patterns.EMAIL_ADDRESS.matcher(trimmedEmail).matches()) {
            _authState.update { it.copy(errorMessage = "Введи корректный email адрес") }
            return
        }
        if (password.length < 6) {
            _authState.update { it.copy(errorMessage = "Пароль должен содержать минимум 6 символов") }
            return
        }
        if (password != confirmPassword) {
            _authState.update { it.copy(errorMessage = "Пароли не совпадают") }
            return
        }

        viewModelScope.launch {
            _authState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = authRepository.registerWithEmail(trimmedEmail, password)
            result.onSuccess { profile ->
                _userProfile.value = profile
                _authState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = null,
                        isAuthenticated = true,
                        isOnboardingCompleted = false
                    )
                }
                onSuccess()
            }.onFailure { error ->
                _authState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = error.message ?: "Ошибка регистрации в Firebase"
                    )
                }
            }
        }
    }

    fun loginWithFirebase(
        email: String,
        password: String,
        onSuccess: (isOnboardingCompleted: Boolean) -> Unit
    ) {
        val trimmedEmail = email.trim()
        if (!Patterns.EMAIL_ADDRESS.matcher(trimmedEmail).matches()) {
            _authState.update { it.copy(errorMessage = "Введи корректный email адрес") }
            return
        }
        if (password.isEmpty()) {
            _authState.update { it.copy(errorMessage = "Введи пароль") }
            return
        }

        viewModelScope.launch {
            _authState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = authRepository.loginWithEmail(trimmedEmail, password)
            result.onSuccess { profile ->
                _userProfile.value = profile
                _authState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = null,
                        isAuthenticated = true,
                        isOnboardingCompleted = profile.isOnboardingCompleted
                    )
                }
                onSuccess(profile.isOnboardingCompleted)
            }.onFailure { error ->
                _authState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = error.message ?: "Ошибка входа через Firebase"
                    )
                }
            }
        }
    }

    fun updatePhone(phone: String) {
        _userProfile.update { it.copy(phone = phone) }
    }

    fun updateName(name: String) {
        _userProfile.update { it.copy(name = name) }
    }

    fun updateEmail(email: String) {
        _userProfile.update { it.copy(email = email) }
    }

    fun updateAge(age: Int) {
        _userProfile.update { it.copy(age = age) }
    }

    fun updateGender(gender: Gender) {
        _userProfile.update { it.copy(gender = gender) }
    }

    fun updateLookingFor(option: LookingForOption) {
        _userProfile.update { it.copy(lookingFor = option) }
    }

    fun toggleInterest(interest: String) {
        _userProfile.update { current ->
            val set = current.interests.toMutableSet()
            if (set.contains(interest)) {
                set.remove(interest)
            } else {
                if (set.size < 3) set.add(interest)
            }
            current.copy(interests = set)
        }
    }

    fun updateInterests(interests: Set<String>) {
        _userProfile.update { it.copy(interests = interests) }
    }

    fun addPhoto(photoUri: String) {
        _userProfile.update { current ->
            current.copy(photos = current.photos + photoUri)
        }
    }

    fun updatePhotos(photos: List<String>) {
        _userProfile.update { it.copy(photos = photos) }
    }

    fun setLocationEnabled(enabled: Boolean) {
        _userProfile.update { it.copy(isLocationEnabled = enabled) }
    }

    fun completeOnboardingAndSaveProfile(
        isLocationEnabled: Boolean,
        onDone: () -> Unit
    ) {
        val uid = _userProfile.value.uid.ifEmpty {
            authRepository.currentUser?.uid
                ?: authRepository.getSavedProfile()?.uid
                ?: "local_${System.currentTimeMillis()}"
        }
        val finalProfile = _userProfile.value.copy(
            uid = uid,
            isLocationEnabled = isLocationEnabled,
            isOnboardingCompleted = true
        )
        _userProfile.value = finalProfile

        viewModelScope.launch {
            _authState.update { it.copy(isLoading = true, errorMessage = null) }
            authRepository.saveUserProfile(uid, finalProfile)
            _authState.update {
                it.copy(
                    isLoading = false,
                    isAuthenticated = true,
                    isOnboardingCompleted = true
                )
            }
            onDone()
        }
    }

    fun logout(onLoggedOut: () -> Unit) {
        authRepository.signOut()
        _userProfile.value = UserProfile()
        _authState.value = AuthUiState(isAuthenticated = false, isOnboardingCompleted = false)
        onLoggedOut()
    }

    fun popFeedCard() {
        _feedProfiles.update { list ->
            if (list.isNotEmpty()) list.drop(1) else sampleFeedProfiles()
        }
    }

    private fun sampleFeedProfiles(): List<FeedCard> = listOf(
        FeedCard(
            id = "1",
            name = "Карина",
            age = 22,
            location = "КАЛИНИНГРАД • 3 КМ ОТ ВАС",
            imageResId = R.drawable.photo_karina
        ),
        FeedCard(
            id = "2",
            name = "Джессика",
            age = 23,
            location = "СВЕТЛОГОРСК • 12 КМ ОТ ВАС",
            imageResId = R.drawable.photo_jessica
        ),
        FeedCard(
            id = "3",
            name = "София",
            age = 21,
            location = "ЗЕЛЕНОГРАДСК • 8 КМ ОТ ВАС",
            imageResId = R.drawable.photo_sofia
        ),
        FeedCard(
            id = "4",
            name = "Дарья",
            age = 24,
            location = "БАЛТИЙСК • 25 КМ ОТ ВАС",
            imageResId = R.drawable.photo_daria
        ),
        FeedCard(
            id = "5",
            name = "Виктория",
            age = 22,
            location = "КАЛИНИНГРАД • 5 КМ ОТ ВАС",
            imageResId = R.drawable.photo_victoria
        )
    )
}
