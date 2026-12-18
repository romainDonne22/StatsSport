package fr.statsport.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import fr.statsport.app.core.PythonCore
import fr.statsport.app.ui.AppNav
import fr.statsport.app.ui.SportDataTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Démarre l'interpréteur Python embarqué (Chaquopy).
        PythonCore.init(applicationContext)
        setContent {
            SportDataTheme {
                AppNav()
            }
        }
    }
}
