package com.darmon.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.darmon.app.core.AppLocale
import com.darmon.app.ui.navigation.DarmonNavHost
import com.darmon.app.ui.theme.DarmonTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    // Локаль применяется до создания View: таджикский по умолчанию
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            DarmonTheme {
                DarmonNavHost()
            }
        }
    }
}
