package com.deepanjanxyz.notepad.core

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.enableEdgeToEdge
import com.deepanjanxyz.notepad.core.ui.CoreViewModel
import com.deepanjanxyz.notepad.core.ui.CoreApp
import com.deepanjanxyz.notepad.core.ui.CoreTheme

class MainActivity : ComponentActivity() {
    private val viewModel: CoreViewModel by viewModels {
        CoreViewModel.Factory((application as CoreApplication).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CoreTheme {
                CoreApp(viewModel)
            }
        }
    }
}
