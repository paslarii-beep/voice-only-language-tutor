/*
 * WHAT: Puts a freshly written temporary file in place of the saved one.
 * HOW: A move that replaces the target; unlike File.renameTo it also works where the target
 * already exists on every platform (the unit tests run on a desktop JVM).
 */
package com.flux.englishtutor.lesson

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** True when [tmp] now is [target]; false when the file system refused. */
fun replaceFile(tmp: File, target: File): Boolean = try {
    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    true
} catch (e: IOException) {
    false
}
