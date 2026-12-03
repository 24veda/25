package com.grammesh.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.viewmodel.compose.viewModel
import com.grammesh.app.ui.AppNav
import com.grammesh.app.ui.GramMeshTheme
import com.grammesh.app.ui.MeshViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            GramMeshTheme {
                val vm: MeshViewModel = viewModel()
                AppNav(vm)
            }
        }
    }
}
