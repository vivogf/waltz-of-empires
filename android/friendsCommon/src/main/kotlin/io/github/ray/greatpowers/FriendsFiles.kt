package io.github.ray.greatpowers

import java.io.File

/** The platform controls access and atomic replacement for its local files. */
internal interface FriendsFiles {
    fun read(file: File): String?
    fun write(file: File, value: String)
    fun delete(file: File)
}
