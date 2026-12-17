/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.analysis

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import app.semapod.sema.analysis.AnalysisMode
import app.semapod.sema.analysis.AnalysisScheduler
import app.semapod.sema.data.SemaPodDatabase
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S5-62: the episodes analysed while the phone had no recognizer for them (no microphone permission, no language
 * pack) are analysed again once it has one. Their records stand ("skip:no recognizer") and nothing else asks for
 * a new run: on a phone where the permission came later, they kept one empty chapter and no transcript.
 */
fun interface RecognizerCatchUp {
    /** Off the main thread. */
    suspend fun run()
}

/** Queues them like a download's analysis: [AnalysisMode.SOON], where automatic analysis is allowed. */
@Singleton
class LibraryCatchUp @Inject constructor(private val db: SemaPodDatabase, private val scheduler: AnalysisScheduler) :
    RecognizerCatchUp {
    override suspend fun run() =
        db.analysisOverviewDao().withoutRecognizer().forEach { scheduler.enqueue(it, AnalysisMode.SOON) }
}

/**
 * Notices the microphone permission arriving, by whatever way (the setup page, Settings, Android's app settings),
 * when the app comes to the front.
 */
@Singleton
class MicWatch @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catchUp: RecognizerCatchUp,
) {
    private val prefs = context.getSharedPreferences("analysis", Context.MODE_PRIVATE)

    /** Off the main thread. */
    suspend fun check() {
        val now = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (now == prefs.getBoolean(KEY_SEEN, false)) return
        prefs.edit { putBoolean(KEY_SEEN, now) }
        if (now) catchUp.run()
    }

    private companion object {
        const val KEY_SEEN = "mic_seen"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CatchUpBinding {
    @Binds
    abstract fun catchUp(library: LibraryCatchUp): RecognizerCatchUp
}
