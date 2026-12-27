package io.github.ray.greatpowers

import java.io.File
import java.io.IOException

internal class FriendsServerStore(
    directory: File,
    private val hosted: FriendsServer? = null,
    private val files: FriendsFiles,
) {
    // Keep the last private server separate from the active choice. The old file remains readable.
    private val privateConfig = File(directory, "friends-server")
    private val selection = File(directory, "friends-server-choice")
    private val lock = FriendsServerStore::class.java

    fun load(): FriendsServer = synchronized(lock) {
        when (files.read(selection)) {
            "hosted" -> hosted ?: throw IOException("hosted server unavailable")
            "usb" -> FriendsServer.parse("", "")
            "private" -> loadPrivate() ?: throw IOException("private server unavailable")
            null -> loadPrivate() ?: hosted ?: FriendsServer.parse("", "")
            else -> throw IOException("invalid server selection")
        }
    }

    fun lastPrivate(): FriendsServer? = synchronized(lock) {
        loadPrivate()?.takeUnless { it.isLoopback }
    }

    fun save(server: FriendsServer) = synchronized(lock) {
        when {
            server.isHosted -> {
                require(server.baseUrl == hosted?.baseUrl)
                files.write(selection, "hosted")
            }
            server.isLoopback -> files.write(selection, "usb")
            else -> {
                files.write(privateConfig, "${server.baseUrl}\n${server.accessKey}\n")
                files.write(selection, "private")
            }
        }
    }

    private fun loadPrivate(): FriendsServer? {
        val text = files.read(privateConfig) ?: return null
        val lines = text.split('\n')
        if (lines.size != 3 || lines.last().isNotEmpty()) throw IOException("invalid server configuration")
        return FriendsServer.parse(lines[0], lines[1])
    }
}
