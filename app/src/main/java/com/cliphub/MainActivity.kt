package com.cliphub

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.cliphub.ui.screens.MainScreen
import com.cliphub.ui.theme.ClipHubTheme
import com.cliphub.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        handleShareIntent(intent)

        setContent {
            ClipHubTheme {
                MainScreen(viewModel = mainViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullBlink()) {
                val cleanUrl = extractUrlFromText(sharedText!!)
                mainViewModel.updateUrlInput(cleanUrl)
                mainViewModel.extractFromUrl(cleanUrl)
            }
        }
    }

    private fun extractUrlFromText(text: String): String {
        val urlRegex = Regex("(https?://[\\w\\d:#@%/;\$()~_?\\+-=\\.\\&]+)", RegexOption.IGNORE_CASE)
        val match = urlRegex.find(text)
        return match?.value ?: text.trim()
    }

    private fun String?.isNullBlink(): Boolean = this == null || this.trim().isEmpty()
}
