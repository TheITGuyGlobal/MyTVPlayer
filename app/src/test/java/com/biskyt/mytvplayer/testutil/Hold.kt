package com.biskyt.mytvplayer.testutil

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Holds a fake server's reply until the test lets it go: `val hold = provider.hold()`,
 * `provider.onCatchup = hold::untilReleased`, then [release] once the test has seen the app without the reply. In
 * place of a delay in milliseconds, which every run waits for in real time, and which can be too short on a slow
 * machine. The server lets go of a reply still held when it closes (a test that failed first), and a reply is held
 * for 30 s at the most.
 */
class Hold {
    private val latch = CountDownLatch(1)

    /** Waits on the server's thread until [release]. */
    fun untilReleased() {
        latch.await(30, TimeUnit.SECONDS)
    }

    fun release() = latch.countDown()
}
