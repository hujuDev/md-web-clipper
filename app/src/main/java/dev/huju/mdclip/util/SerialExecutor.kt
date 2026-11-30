package dev.huju.mdclip.util

import java.util.concurrent.Executor

/**
 * Runs tasks one at a time, in submission order, on a shared [target]
 * executor: a serial lane over a thread pool.
 */
internal class SerialExecutor(private val target: Executor) : Executor {
    private val tasks = ArrayDeque<Runnable>()
    private var active: Runnable? = null

    @Synchronized
    override fun execute(command: Runnable) {
        tasks.addLast(
            Runnable {
                try {
                    command.run()
                } finally {
                    scheduleNext()
                }
            },
        )
        if (active == null) {
            scheduleNext()
        }
    }

    @Synchronized
    private fun scheduleNext() {
        active = tasks.removeFirstOrNull()
        active?.let { target.execute(it) }
    }
}
