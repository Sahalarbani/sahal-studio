package com.sahalarbani.sahalstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.sahalarbani.sahalstudio.ui.WorkerScreen
import com.sahalarbani.sahalstudio.ui.WorkerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { WorkerTheme { WorkerScreen() } }
    }
}
