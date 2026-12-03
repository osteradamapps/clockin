package com.osteradamapps.clockin

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.osteradamapps.clockin.ui.AppRoot
import com.osteradamapps.clockin.ui.theme.ShaotTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ShaotTheme {
                AppRoot()
            }
        }
    }
}
