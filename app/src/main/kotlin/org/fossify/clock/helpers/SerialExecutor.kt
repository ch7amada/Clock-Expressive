package org.fossify.clock.helpers

import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Runs tasks one after another, in order. Its only thread ends when there is nothing to do. */
fun newSerialExecutor(name: String): ExecutorService =
    ThreadPoolExecutor(1, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue()) { task -> Thread(task, name) }
        .apply { allowCoreThreadTimeOut(true) }
