package com.voozduh.desktop

import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** xray.exe дочерним процессом. Консольного окна нет: Java на Windows запускает процессы с CREATE_NO_WINDOW. */
class XrayCore(private val dir: File) {
    private var process: Process? = null
    private val log = File(dir, "xray.log")

    val running: Boolean get() = process?.isAlive == true

    /** Запускает ядро и ждёт, пока откроется локальный порт [waitPort]. */
    @Synchronized
    fun start(configJson: String, waitPort: Int) {
        stop()
        dir.mkdirs()
        val cfg = File(dir, "xray.json").apply { writeText(configJson) }
        val p = ProcessBuilder(binary().absolutePath, "run", "-c", cfg.absolutePath)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .start()
        process = p
        val deadline = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive) throw IllegalStateException("Ядро не запустилось: " + log.readText().takeLast(300))
            if (portOpen(waitPort)) return
            Thread.sleep(150)
        }
        stop()
        throw IllegalStateException("Ядро не отвечает")
    }

    @Synchronized
    fun stop() {
        process?.let { p ->
            p.destroy()
            if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
        }
        process = null
    }

    companion object {
        /** xray.exe рядом с приложением (ресурсы сборки); при разработке — из desktop/resources/windows. */
        fun binary(): File {
            val name = if (System.getProperty("os.name").startsWith("Windows")) "xray.exe" else "xray"
            System.getProperty("compose.application.resources.dir")?.let { File(it, name).takeIf(File::exists)?.let { f -> return f } }
            System.getenv("VOOZDUH_XRAY")?.let { return File(it) }
            return File("resources/windows", name)
        }

        fun freePort(): Int = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }

        fun portOpen(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 300) }
        }.isSuccess
    }
}
