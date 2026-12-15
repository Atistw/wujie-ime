package com.shanjie.ime

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal fun writeAtomically(target: Path, write: (Path) -> Unit) {
    Files.createDirectories(target.parent)
    val temp = Files.createTempFile(target.parent, ".shanjie-", ".tmp")
    try {
        write(temp)
        Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}
