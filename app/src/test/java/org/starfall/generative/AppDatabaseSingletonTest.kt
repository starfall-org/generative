package org.starfall.generative

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.database.room.AppDatabase

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = LibraryTestApplication::class)
class AppDatabaseSingletonTest {
    @Test fun concurrentCallersShareTheApplicationDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val count = 8
        val barrier = CyclicBarrier(count)
        val pool = Executors.newFixedThreadPool(count)
        try {
            val tasks = (1..count).map {
                pool.submit<AppDatabase> {
                    barrier.await(10, TimeUnit.SECONDS)
                    AppDatabase.getInstance(context)
                }
            }
            val databases = tasks.map { it.get(20, TimeUnit.SECONDS) }
            databases.forEach { assertSame(databases.first(), it) }
        } finally {
            pool.shutdownNow()
        }
    }
}
