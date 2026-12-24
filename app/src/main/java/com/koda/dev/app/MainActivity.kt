package com.koda.dev.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.koda.dev.app.navigation.AppNavHost
import com.koda.dev.core.ui.theme.KodaDevTheme
import dagger.hilt.android.AndroidEntryPoint
import java.time.Duration
import java.time.Instant

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_KodaDev) // drops the launch-only window background
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) finishSplashAnimation()
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        setContent {
            KodaDevTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    AppNavHost()
                }
            }
        }
    }

    /** Lets the splash mark finish on fast cold starts. Holds the splash 700 ms at most. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun finishSplashAnimation() {
        splashScreen.setOnExitAnimationListener { view ->
            val start = view.iconAnimationStart
            val length = view.iconAnimationDuration
            val remaining = if (start != null && length != null) {
                length.minus(Duration.between(start, Instant.now())).toMillis().coerceIn(0L, 700L)
            } else {
                0L
            }
            view.postDelayed({ view.remove() }, remaining)
        }
    }
}
