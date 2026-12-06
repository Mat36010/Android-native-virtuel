package com.vortex.inspector

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vortex.inspector.ui.InspectorScreen
import com.vortex.inspector.ui.theme.VortexInspectorTheme

class MainActivity : ComponentActivity() {

    private val viewModel: InspectorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            VortexInspectorTheme {
                val state by viewModel.repository.state.collectAsState()
                InspectorScreen(state = state, viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.checkConnectionNow()
    }
}
