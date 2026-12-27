package com.mijiadirect.coui.core

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Keep serial queues ordered without keeping idle threads in long-lived hosts. */
internal fun idleWorkers(name: String, parallelism: Int = 1) = ThreadPoolExecutor(
    parallelism, parallelism, 20L, TimeUnit.SECONDS, LinkedBlockingQueue(),
) { job -> Thread(job, name).apply { isDaemon = true } }.apply {
    allowCoreThreadTimeOut(true)
}
