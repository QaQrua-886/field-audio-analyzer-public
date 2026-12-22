package com.fieldaudio.analyzer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fieldaudio.analyzer.ui.AppViewModel
import com.fieldaudio.analyzer.ui.MainScreen
import com.fieldaudio.analyzer.ui.theme.AppTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                val vm: AppViewModel = viewModel()
                MainScreen(vm)
            }
        }
    }
}
