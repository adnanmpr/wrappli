package net.wzmn.wrappli.apkengine

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** "Update all" builds several apps at once: each must come out as when built alone. */
class ParallelBuildTest {
    private val template = File(System.getProperty("wrappli.templateApk"))

    private fun unsigned(i: Int): ByteArray {
        val out = File.createTempFile("parallel", ".apk")
        try {
            val spec = ShellSpec("net.wzmn.wrappli.com.example.h$i", "אפליקציה $i", i + 1, """{"name":"$i"}""".toByteArray(), "site$i.example.com", cleartext = i % 2 == 0)
            ApkEngine.writeUnsigned(template, spec, out)
            return out.readBytes()
        } finally {
            out.delete()
        }
    }

    @Test fun sameAsAlone() {
        val alone = (0 until 12).map(::unsigned)
        val pool = Executors.newFixedThreadPool(6)
        try {
            val together = (0 until 48).map { n -> pool.submit(Callable { n % 12 to unsigned(n % 12) }) }.map { it.get() }
            for ((i, bytes) in together) assertArrayEquals("app $i", alone[i], bytes)
        } finally {
            pool.shutdownNow()
        }
    }
}
