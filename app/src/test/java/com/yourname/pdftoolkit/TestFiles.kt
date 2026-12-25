package com.yourname.pdftoolkit

import androidx.core.content.FileProvider

object TestFiles {
    /**
     * FileProvider remembers its folders for the life of the process. Robolectric gives every
     * test new folders in the same process, so the memory has to go between tests.
     */
    fun resetFileProvider() {
        FileProvider::class.java.getDeclaredField("sCache").run {
            isAccessible = true
            (get(null) as MutableMap<*, *>).clear()
        }
    }
}
