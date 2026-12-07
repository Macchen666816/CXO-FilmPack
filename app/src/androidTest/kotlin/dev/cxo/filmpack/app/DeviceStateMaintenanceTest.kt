package dev.cxo.filmpack.app

import android.os.Bundle
import android.test.InstrumentationTestCase
import android.test.InstrumentationTestRunner
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Explicit maintenance action around a real-device regression run; ordinary test runs do nothing. */
@Suppress("DEPRECATION")
class DeviceStateMaintenanceTest : InstrumentationTestCase() {
    fun testPreserveDeviceState() {
        val args = (instrumentation as InstrumentationTestRunner).arguments
        val action = args.getString("deviceStateAction") ?: return
        require(action in listOf("snapshot", "restore"))
        val context = instrumentation.targetContext
        val root = context.filesDir.parentFile!!
        val archive = File(context.getExternalFilesDir(null), "cxo-pre-regression-state.zip")
        fun managed(file: File): Boolean {
            val path = file.relativeTo(root).invariantSeparatorsPath
            return path.startsWith("shared_prefs/") || path.startsWith("files/photo-library-v1") ||
                path == "files/library-thumbs" || path.startsWith("files/library-thumbs/")
        }
        fun roots() = root.listFiles().orEmpty().flatMap { folder ->
            when (folder.name) {
                "shared_prefs" -> listOf(folder)
                "files" -> folder.listFiles().orEmpty().filter(::managed)
                else -> emptyList()
            }
        }
        if (action == "snapshot") {
            check(!archive.exists()) { "Previous backup exists; preserve it before taking another snapshot" }
            val temporary = File(archive.path + ".tmp")
            ZipOutputStream(temporary.outputStream()).use { zip ->
                for (base in roots()) for (file in base.walkTopDown().filter { it.isFile }) {
                    check(managed(file))
                    zip.putNextEntry(ZipEntry(file.relativeTo(root).invariantSeparatorsPath))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry("SNAPSHOT")); zip.write("CXO device state v1".toByteArray()); zip.closeEntry()
            }
            check(temporary.renameTo(archive))
        } else {
            check(archive.isFile)
            // Validate the complete archive before touching current state.
            val files = linkedMapOf<String, ByteArray>()
            ZipInputStream(archive.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == "SNAPSHOT") { check(String(zip.readBytes()) == "CXO device state v1"); continue }
                    val file = File(root, entry.name)
                    check(file.canonicalPath.startsWith(root.canonicalPath + "/") && managed(file))
                    check(files.put(entry.name, zip.readBytes()) == null)
                }
            }
            roots().forEach { check(it.deleteRecursively()) }
            for ((path, bytes) in files) {
                val file = File(root, path); file.parentFile!!.mkdirs(); file.writeBytes(bytes)
                check(file.readBytes().contentEquals(bytes))
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
        instrumentation.sendStatus(2, Bundle().apply {
            putString("deviceState", "$action archive=${archive.absolutePath} sha256=$digest bytes=${archive.length()}")
        })
    }
}
