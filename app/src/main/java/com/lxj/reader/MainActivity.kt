package com.lxj.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.lxj.reader.data.settings.ReaderSettings
import com.lxj.reader.ui.home.HomeScreen
import com.lxj.reader.ui.home.HomeViewModel
import com.lxj.reader.ui.reader.ReaderScreen
import com.lxj.reader.ui.reader.ReaderViewModel
import com.lxj.reader.ui.settings.SettingsScreen
import com.lxj.reader.ui.theme.LxjReaderTheme

private data class IncomingFileRequest(
    val seq: Long,
    val uri: Uri,
    val mimeType: String?
)

class MainActivity : ComponentActivity() {

    private var nextRequestSeq = 0L
    private var incomingRequest by mutableStateOf<IncomingFileRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureIncomingIntent(intent)

        val container = (application as LxjReaderApplication).container

        setContent {
            val settings by container.settingsRepository.settings
                .collectAsStateWithLifecycle(initialValue = ReaderSettings())

            LxjReaderTheme(themeMode = settings.themeMode) {
                val navController = rememberNavController()
                val homeViewModel: HomeViewModel = viewModel(
                    factory = HomeViewModel.Factory(container.documentRepository)
                )

                var handledSeq by rememberSaveable { mutableLongStateOf(0L) }
                var isImportingExternal by remember { mutableStateOf(false) }

                val req = incomingRequest
                LaunchedEffect(req?.seq) {
                    if (req != null && req.seq != handledSeq) {
                        handledSeq = req.seq
                        isImportingExternal = true
                        val result = container.documentRepository.importAndRecord(
                            uri = req.uri,
                            intentMimeType = req.mimeType,
                            contentResolver = this@MainActivity.contentResolver
                        )
                        isImportingExternal = false
                        result
                            .onSuccess { doc ->
                                navController.navigate("reader/${doc.id}") {
                                    launchSingleTop = true
                                }
                            }
                            .onFailure { err ->
                                Toast.makeText(
                                    this@MainActivity,
                                    err.message ?: "无法打开该外部文档",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = "home"
                    ) {
                        composable("home") {
                            HomeScreen(
                                viewModel = homeViewModel,
                                onOpenDocument = { doc ->
                                    navController.navigate("reader/${doc.id}") {
                                        launchSingleTop = true
                                    }
                                },
                                onOpenSettings = {
                                    navController.navigate("settings")
                                }
                            )
                        }

                        composable(
                            route = "reader/{docId}",
                            arguments = listOf(navArgument("docId") { type = NavType.StringType })
                        ) { backStackEntry ->
                            val docId = backStackEntry.arguments?.getString("docId").orEmpty()
                            val readerViewModel: ReaderViewModel = viewModel(
                                key = "reader_$docId",
                                factory = ReaderViewModel.Factory(
                                    docId = docId,
                                    repository = container.documentRepository,
                                    markdownEngine = container.markdownEngine,
                                    wordEngineRegistry = container.wordEngineRegistry,
                                    spreadsheetEngine = container.spreadsheetEngine
                                )
                            )
                            ReaderScreen(
                                viewModel = readerViewModel,
                                settingsRepository = container.settingsRepository,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable("settings") {
                            SettingsScreen(
                                settingsRepository = container.settingsRepository,
                                documentRepository = container.documentRepository,
                                wordEngineRegistry = container.wordEngineRegistry,
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }

                    if (isImportingExternal) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.35f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                tonalElevation = 6.dp,
                                shadowElevation = 8.dp
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    CircularProgressIndicator()
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        text = "正在读取外部文档…",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureIncomingIntent(intent)
    }

    private fun captureIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data ?: firstClipUri(intent)
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.data
                ?: firstClipUri(intent)
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra(
                Intent.EXTRA_STREAM,
                Uri::class.java
            )?.firstOrNull() ?: firstClipUri(intent)
            else -> null
        }
        if (uri != null) {
            incomingRequest = IncomingFileRequest(
                seq = ++nextRequestSeq,
                uri = uri,
                mimeType = intent.type
            )
        }
    }

    private fun firstClipUri(intent: Intent): Uri? {
        val clip = intent.clipData ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0)?.uri
    }
}
