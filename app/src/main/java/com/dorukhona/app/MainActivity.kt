package com.dorukhona.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.dorukhona.app.ui.navigation.DorukhonaAppRoot
import com.dorukhona.app.ui.theme.DorukhonaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as DorukhonaApp
        setContent {
            DorukhonaTheme {
                DorukhonaAppRoot(repository = app.repository)
            }
        }
    }
}
