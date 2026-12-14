package com.cforge.ide

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.cforge.ide.core.ProjectManager
import com.cforge.ide.core.ToolchainManager
import com.cforge.ide.ui.IdeScreen
import com.cforge.ide.ui.theme.IntUiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val projectManager = ProjectManager(applicationContext)
        val toolchain = ToolchainManager(applicationContext)
        setContent {
            IntUiTheme {
                IdeScreen(
                    projectManager = projectManager,
                    toolchain = toolchain
                )
            }
        }
    }
}
