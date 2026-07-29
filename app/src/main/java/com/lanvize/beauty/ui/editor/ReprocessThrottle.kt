package com.lanvize.beauty.ui.editor

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Static-image reprocess throttle: while processing, only the latest request is kept; if new requests
 * arrive during a run, one follow-up run is scheduled after the current one finishes.
 *
 * Decoupled from Bitmap ([action] performs beauty processing and publishing), so JVM tests can verify
 * throttling by counting action invocations.
 */
internal class ReprocessThrottle(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val action: suspend () -> Unit,
) {
    private val lock = Any()
    private var running = false
    private var pending = false

    /** Requests one reprocess. Runs immediately if idle; sets pending if busy and runs once more after the current pass. */
    fun request() {
        synchronized(lock) {
            if (running) {
                pending = true
                return
            }
            running = true
        }
        scope.launch(dispatcher) {
            try {
                while (true) {
                    synchronized(lock) { pending = false }
                    action()
                    synchronized(lock) {
                        if (!pending) {
                            running = false
                            return@launch
                        }
                    }
                }
            } catch (t: Throwable) {
                synchronized(lock) { running = false }
            }
        }
    }
}
