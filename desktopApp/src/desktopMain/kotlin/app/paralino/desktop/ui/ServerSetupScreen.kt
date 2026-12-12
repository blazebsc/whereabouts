package app.paralino.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.paralino.core.db.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

// Desktop port of Android's fork ServerSetupScreen (same layout/flow):
// point the app at a self-hosted backend by URL; /config reports the
// endpoint + project id; saving restarts the process to rewire DI.

@Composable
fun ServerSetupScreen(
    appPrefs: AppPrefs,
    onConfigured: () -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<SetupStatus>(SetupStatus.Idle) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Connect to your server",
            style = MaterialTheme.typography.h5,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            text = "Enter the URL of your Whereabouts backend. " +
                "Everything else (endpoint, project, plans) is detected automatically.",
            style = MaterialTheme.typography.body2,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.size(24.dp))

        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Server URL") },
            placeholder = { Text("https://your-server.example.com") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            enabled = status !is SetupStatus.Working,
        )
        Spacer(modifier = Modifier.size(16.dp))

        when (val s = status) {
            is SetupStatus.Working -> {
                CircularProgressIndicator(modifier = Modifier.size(28.dp))
            }

            is SetupStatus.Error -> {
                Text(
                    text = s.message,
                    color = MaterialTheme.colors.error,
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.size(16.dp))
                Button(
                    onClick = {
                        scope.launch {
                            status = SetupStatus.Working
                            status = connect(url, appPrefs, onConfigured)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Retry")
                }
            }

            else -> {
                Button(
                    onClick = {
                        scope.launch {
                            status = SetupStatus.Working
                            status = connect(url, appPrefs, onConfigured)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = url.isNotBlank(),
                ) {
                    Text("Connect")
                }
            }
        }
    }
}

internal sealed interface SetupStatus {
    data object Idle : SetupStatus
    data object Working : SetupStatus
    data class Error(val message: String) : SetupStatus
}

internal suspend fun connect(rawUrl: String, appPrefs: AppPrefs, onConfigured: () -> Unit): SetupStatus {
    return withContext(Dispatchers.IO) {
        val normalized = rawUrl.trim()
            .removeSuffix("/")
            .removeSuffix("/v1")
            .let { if (it.startsWith("http")) it else "https://$it" }

        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()

        try {
            val response = client.newCall(
                Request.Builder().url("$normalized/config").get().build(),
            ).execute()

            response.use {
                if (!it.isSuccessful) {
                    return@withContext SetupStatus.Error(
                        "Server responded with HTTP ${it.code}. Check the URL and that your backend is running.",
                    )
                }
                val body = it.body?.string().orEmpty()
                val data = runCatching { Json.parseToJsonElement(body).jsonObject["data"]?.jsonObject }.getOrNull()
                    ?: return@withContext SetupStatus.Error("Unexpected response from server (missing data).")

                val serverUrl = data["serverUrl"]?.jsonPrimitive?.content.orEmpty()
                val projectId = data["projectId"]?.jsonPrimitive?.content.orEmpty()
                if (serverUrl.isBlank() || projectId.isBlank()) {
                    return@withContext SetupStatus.Error(
                        "Server reachable but did not report its endpoint/project. " +
                            "Update your backend deployment to the latest version.",
                    )
                }

                appPrefs.selfHostServerUrl = serverUrl
                appPrefs.selfHostProjectId = projectId
                appPrefs.selfHostPublicUrl = normalized
                // java.util.prefs writes are async; flush before restart.
                runCatching {
                    java.util.prefs.Preferences.userRoot().node("paralino.prefs_user").flush()
                }
                onConfigured()
                SetupStatus.Working
            }
        } catch (e: Exception) {
            SetupStatus.Error("Could not reach server: ${e.message ?: "connection failed"}")
        }
    }
}

fun restartDesktopApp() {
    val info = ProcessHandle.current().info()
    val command = info.command().orElse("java")
    val args = info.arguments().orElse(emptyArray())
    ProcessBuilder(listOf(command) + args)
        .inheritIO()
        .start()
    Thread.sleep(300)
    kotlin.system.exitProcess(0)
}
