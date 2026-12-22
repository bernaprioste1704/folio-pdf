package app.folio.pdf

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.folio.pdf.data.Look
import app.folio.pdf.ui.Tool
import app.folio.pdf.ui.home.HomeModel
import app.folio.pdf.ui.home.HomeScreen
import app.folio.pdf.ui.theme.FolioTheme
import app.folio.pdf.ui.tools.MergeScreen
import app.folio.pdf.ui.viewer.ViewerModel
import app.folio.pdf.ui.viewer.ViewerScreen

class MainActivity : ComponentActivity() {
    private val home by viewModels<HomeModel>()
    private var received by mutableStateOf<List<Uri>>(emptyList())

    /** The document another app sent here. Going back from it returns to that app. */
    private var visiting by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) received = pdfs(intent) else visiting = savedInstanceState.getString("visiting")
        setContent {
            val look = home.settings.look
            val dark = when (look) { Look.SYSTEM -> isSystemInDarkTheme(); Look.LIGHT -> false; Look.DARK -> true }
            SideEffect {
                val clear = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                enableEdgeToEdge(style, style)
            }
            FolioTheme(look) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Screens() } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        received = pdfs(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("visiting", visiting)
    }

    private fun pdfs(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_VIEW -> listOfNotNull(intent.data)
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }.filter { it.scheme == "content" || (it.scheme == "file" && !inside(it)) }

    /** Another app must not be able to point Folio at Folio's own private files. */
    private fun inside(uri: Uri) = runCatching { java.io.File(uri.path!!).canonicalPath.contains("/$packageName/") }.getOrDefault(true)

    @androidx.compose.runtime.Composable
    private fun Screens() {
        val nav = rememberNavController()
        fun show(id: String, tool: Tool? = null) = nav.navigate("doc/$id?tool=${tool?.name.orEmpty()}") { popUpTo("home") }

        LaunchedEffect(received) {
            val files = received
            if (files.isEmpty()) return@LaunchedEffect
            received = emptyList()
            nav.popBackStack("home", false)
            if (files.size == 1) home.open(files[0]) { visiting = it; show(it) }
            else { home.merging = emptyList(); home.addToMerge(files) { nav.navigate("merge") } }
        }

        NavHost(nav, "home") {
            composable("home") { HomeScreen(home, ::show) { nav.navigate("merge") } }
            composable("merge") { MergeScreen(home, { show(it) }) { home.merging = emptyList(); nav.popBackStack() } }
            composable("doc/{id}?tool={tool}") { entry ->
                val id = entry.arguments!!.getString("id")!!
                val tool = entry.arguments?.getString("tool")?.let { t -> Tool.entries.firstOrNull { it.name == t } }
                val vm = viewModel<ViewerModel>(factory = viewModelFactory { initializer { ViewerModel(application, id) } })
                ViewerScreen(vm, tool, { visiting = it.takeIf { visiting == id }; show(it) }) {
                    nav.popBackStack("home", false)
                    if (visiting == id) { visiting = null; moveTaskToBack(true) }
                }
            }
        }
    }
}
