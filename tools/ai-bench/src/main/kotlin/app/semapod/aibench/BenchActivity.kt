/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.aibench

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * SemaPod AI capability probe + benchmark (S0-02). Developer tool, never shipped.
 *
 * adb automation (see docs/DEVICE_TESTS.md):
 *   adb shell am start -n app.semapod.aibench/.BenchActivity \
 *     --es suites probe,asr,diar,llm --es engines whisper-tiny,gemini --ei threads 4 \
 *     --ez fixture false --ez downloads false --ef maxAsrSeconds 600 --es diarThresholds 0.5,0.7,0.9
 * Progress goes to logcat tag "SemaBench"; the report path is logged at the end.
 */
class BenchActivity : ComponentActivity() {
    private val logLines = mutableStateListOf<String>()
    private val running = mutableStateOf(false)
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // long runs must not be paused by screen-off
        setContent {
            BenchTheme {
                BenchScreen(
                    lines = logLines,
                    running = running.value,
                    onProbe = { start(BenchOptions(suites = setOf(BenchOptions.SUITE_PROBE))) },
                    onFixture = { start(BenchOptions(useFixture = true)) },
                    onFull = { start(BenchOptions()) },
                )
            }
        }
        optionsFrom(intent)?.let(::start)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        optionsFrom(intent)?.let(::start)
    }

    private fun start(options: BenchOptions) {
        if (job?.isActive == true) {
            logLines += "Already running; ignoring new request."
            return
        }
        logLines.clear()
        running.value = true
        job = lifecycleScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    BenchRunner(applicationContext, options) { line ->
                        lifecycleScope.launch { logLines += line }
                    }.run()
                }
            } finally {
                running.value = false
            }
        }
    }

    /** Only intents that carry bench extras start a run; a plain launcher tap just opens the UI. */
    private fun optionsFrom(intent: Intent?): BenchOptions? {
        val extras = intent?.extras?.takeIf { it.containsKey(EXTRA_SUITES) || it.containsKey(EXTRA_FIXTURE) }
            ?: return null
        val defaults = BenchOptions()
        fun list(key: String) = extras.getString(key)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        return BenchOptions(
            suites = list(EXTRA_SUITES)?.toSet() ?: defaults.suites,
            engines = list(EXTRA_ENGINES)?.toSet() ?: emptySet(),
            useFixture = extras.getBoolean(EXTRA_FIXTURE, false),
            threads = extras.getInt(EXTRA_THREADS, defaults.threads),
            maxAsrSeconds = extras.getFloat(EXTRA_MAX_ASR_S, defaults.maxAsrSeconds.toFloat()).toDouble(),
            allowModelDownloads = extras.getBoolean(EXTRA_DOWNLOADS, false),
            llmBackends = list(EXTRA_LLM_BACKENDS)?.map { it.uppercase() } ?: defaults.llmBackends,
            diarThresholds = list(EXTRA_DIAR_THRESHOLDS)?.map { it.toFloat() } ?: defaults.diarThresholds,
        )
    }

    companion object {
        const val EXTRA_SUITES = "suites"
        const val EXTRA_ENGINES = "engines"
        const val EXTRA_FIXTURE = "fixture"
        const val EXTRA_THREADS = "threads"
        const val EXTRA_MAX_ASR_S = "maxAsrSeconds"
        const val EXTRA_DOWNLOADS = "downloads"
        const val EXTRA_LLM_BACKENDS = "llmBackends"
        const val EXTRA_DIAR_THRESHOLDS = "diarThresholds"
    }
}

@Composable
private fun BenchTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun BenchScreen(
    lines: List<String>,
    running: Boolean,
    onProbe: () -> Unit,
    onFixture: () -> Unit,
    onFull: () -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.animateScrollToItem(lines.lastIndex) }
    Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
        Column(modifier = Modifier.padding(padding).padding(16.dp)) {
            Text("SemaPod AI Bench", style = MaterialTheme.typography.headlineSmall)
            Text(if (running) "Running …" else "Idle", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 12.dp)) {
                Button(onClick = onProbe, enabled = !running) { Text("Probe") }
                OutlinedButton(onClick = onFixture, enabled = !running) { Text("Fakes") }
                Button(onClick = onFull, enabled = !running) { Text("Full bench") }
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(lines) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            }
        }
    }
}
