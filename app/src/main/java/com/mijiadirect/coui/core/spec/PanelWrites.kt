package com.mijiadirect.coui.core.spec

import java.util.concurrent.Executor

/** Preserve tap order per property. Sliders and enum chips only need the last waiting value. */
internal class PanelWrites(private val executor: Executor) {
    private val pending = mutableMapOf<String, ArrayDeque<() -> Unit>>()

    fun enqueue(key: String, replacePending: Boolean = true, task: () -> Unit) {
        synchronized(pending) {
            val queue = pending[key]
            if (queue != null) {
                if (replacePending) queue.clear()
                queue.addLast(task)
                return
            }
            pending[key] = ArrayDeque()
        }
        dispatch(key, task)
    }

    private fun dispatch(key: String, task: () -> Unit) {
        executor.execute {
            try {
                task()
            } finally {
                val next = synchronized(pending) {
                    pending.getValue(key).removeFirstOrNull().also { if (it == null) pending.remove(key) }
                }
                if (next != null) dispatch(key, next)
            }
        }
    }
}
