package io.github.ray.greatpowers

import android.util.AtomicFile
import java.io.File
import java.io.IOException

internal object AndroidFriendsFiles : FriendsFiles {
    override fun read(file: File): String? {
        // AtomicFile recovers a previous Android backup on the first read.
        if (!file.exists() && !File(file.path + ".bak").exists() && !File(file.path + ".new").exists()) return null
        return AtomicFile(file).readFully().decodeToString()
    }

    override fun write(file: File, value: String) {
        val atomic = AtomicFile(file)
        val bytes = value.encodeToByteArray()
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (e: IOException) {
            atomic.failWrite(output)
            throw e
        }
        if (!atomic.readFully().contentEquals(bytes)) throw IOException("failed to save Friends data")
    }

    override fun delete(file: File) = AtomicFile(file).delete()
}
