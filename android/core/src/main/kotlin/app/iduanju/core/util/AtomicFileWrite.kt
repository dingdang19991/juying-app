package app.iduanju.core.util

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Publish a complete file in one rename. Never unlink the previous version to make room. */
fun File.writeBytesAtomically(bytes: ByteArray) {
    val dir = absoluteFile.parentFile ?: throw IOException("Missing parent for $name")
    if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create directory for $name")
    val tmp = File.createTempFile(".idj-", ".tmp", dir)
    try {
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(this)) {
            // Windows File.renameTo cannot overwrite a file. Android normally replaces it directly.
            if (!isFile) throw IOException("Cannot replace $name")
            Files.move(tmp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        tmp.delete()
    }
}
