package com.koda.dev.core.data

import android.content.Context
import android.content.SharedPreferences
import com.koda.dev.core.model.SttEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

interface SttPreferencesRepository {
    val engineFlow: StateFlow<SttEngine>
    fun getEngine(): SttEngine
    fun setEngine(engine: SttEngine)
}

@Singleton
class DefaultSttPreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context
) : SttPreferencesRepository {

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val _engineFlow: MutableStateFlow<SttEngine> by lazy {
        MutableStateFlow(loadEngine())
    }
    override val engineFlow: StateFlow<SttEngine>
        get() = _engineFlow.asStateFlow()

    private fun loadEngine(): SttEngine {
        val raw = prefs.getString(KEY_ENGINE, null) ?: return SttEngine.SYSTEM
        return runCatching { SttEngine.valueOf(raw) }.getOrDefault(SttEngine.SYSTEM)
    }

    override fun getEngine(): SttEngine = _engineFlow.value

    override fun setEngine(engine: SttEngine) {
        prefs.edit().putString(KEY_ENGINE, engine.name).apply()
        _engineFlow.value = engine
    }

    companion object {
        private const val PREFS_NAME = "stt_preferences"
        private const val KEY_ENGINE = "stt_engine"
    }
}
